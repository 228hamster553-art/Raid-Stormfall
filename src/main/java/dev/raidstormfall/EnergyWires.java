package dev.raidstormfall;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.network.PacketDistributor;

final class EnergyWires extends SavedData {
    static final int RANGE=24;
    private static final String SELECTION="StormfallWireStart";
    private static final int MAX_COMPONENT=128, MAX_VISIBLE=256, MAX_ROUTE=128;
    private static final Factory<EnergyWires> FACTORY=new Factory<>(EnergyWires::new,EnergyWires::read,null);
    record End(BlockPos pos,int port) {
        CompoundTag write(){
            var out=new CompoundTag();
            out.putLong("Pos",pos.asLong());
            out.putInt("Port",port);
            return out;
        }
        static End read(CompoundTag in){return new End(BlockPos.of(in.getLong("Pos")),in.getInt("Port"));}
    }
    private record Link(End a,End b,List<BlockPos> route,int lane){}
    private record ClampLane(BlockPos pos,int lane){}
    private final Set<Link> links=new java.util.LinkedHashSet<>();
    private final java.util.Map<Link,Integer> colors=new HashMap<>();
    private static final int DEFAULT_COLOR=0x323136;

    private static int portAt(net.minecraft.world.level.BlockGetter level,net.minecraft.world.level.block.state.BlockState state,BlockHitResult hit){
        if(state.is(EnergyStorage.BLOCK.get()))return EnergyStorage.contactAt(state,hit);
        if(state.is(PhysicalRecycler.BLOCK.get()))return PhysicalRecycler.contactAt(state,hit);
        if(state.is(AuxiliaryDisplay.BLOCK.get()))return AuxiliaryDisplay.contactAt(state,hit);
        if(state.is(CalibrationConsole.BLOCK.get()))return CalibrationConsole.contactAt(state,hit);
        if(state.is(PowerCables.LOCKER.get()))return DeathLocker.contactAt(level,state,hit);
        return Vant.Computer.energyWirePort(state,hit)?0:-1;
    }
    private final java.util.Map<End,Link> ports=new HashMap<>();
    private final java.util.Map<ClampLane,Link> clamps=new HashMap<>();
    private final java.util.Map<BlockPos,Set<Link>> neighbors=new HashMap<>();

    static EnergyWires get(ServerLevel level){return level.getDataStorage().computeIfAbsent(FACTORY,"stormfall_energy_wires");}

    static final class WireItem extends Item {
        WireItem(){super(new Properties());}
        static InteractionResult connect(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event){
            var level=event.getLevel();
            var pos=event.getPos();
            var state=level.getBlockState(pos);
            int port=portAt(level,state,event.getHitVec());
            boolean clamp=state.is(CableClamp.BLOCK.get());
            if(port<0&&!clamp)return InteractionResult.PASS;
            if(event.getEntity() instanceof ServerPlayer player&&level instanceof ServerLevel server){
                var stack=event.getItemStack();
                var graph=get(server);
                var end=new End(pos,port);
                if(player.isShiftKeyDown()){
                    clear(stack);
                    graph.snapshot(player);
                    return InteractionResult.CONSUME;
                }
                var custom=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound(SELECTION);
                if(!validSelection(server,custom)){
                    if(clamp){EnergyStorage.hint(player,"wire.clamp_start");return InteractionResult.CONSUME;}
                    if(graph.ports.containsKey(end)){EnergyStorage.hint(player,"wire.occupied");return InteractionResult.CONSUME;}
                    var start=end.write();
                    start.putString("Dimension",server.dimension().location().toString());
                    CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.put(SELECTION,start));
                    EnergyStorage.hint(player,"wire.first");
                    return InteractionResult.CONSUME;
                }
                var start=End.read(custom);
                var route=route(custom);
                int lane=readLane(custom);
                if(clamp){
                    if(route.isEmpty())lane=CableClamp.laneAt(state,event.getHitVec());
                    graph.extend(player,stack,custom,start,route,pos,lane);
                    return InteractionResult.CONSUME;
                }
                if(start.equals(end)){clear(stack);graph.snapshot(player);return InteractionResult.CONSUME;}
                var previous=route.isEmpty()?start.pos():route.getLast();
                if(start.pos().equals(pos)||previous.distSqr(pos)>RANGE*RANGE){
                    EnergyStorage.hint(player,"wire.range",RANGE);
                    return InteractionResult.CONSUME;
                }
                if(graph.ports.containsKey(start)||graph.ports.containsKey(end)){
                    EnergyStorage.hint(player,"wire.occupied");return InteractionResult.CONSUME;
                }
                for(var waypoint:route){
                    if(!server.hasChunkAt(waypoint)||!server.getBlockState(waypoint).is(CableClamp.BLOCK.get())
                            ||graph.clamps.containsKey(new ClampLane(waypoint,lane))){
                        EnergyStorage.hint(player,"wire.clamp_invalid");
                        return InteractionResult.CONSUME;
                    }
                }
                var connected=graph.component(server,start.pos(),false);
                if(!connected.contains(pos)&&connected.size()+graph.component(server,pos,false).size()>MAX_COMPONENT){
                    EnergyStorage.hint(player,"wire.limit");return InteractionResult.CONSUME;
                }
                graph.add(new Link(start,end,route,lane));
                graph.setDirty();
                clear(stack);
                if(!player.isCreative())stack.shrink(1);
                graph.snapshot(player);
                EnergyStorage.hint(player,"wire.connected");
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        private static void clear(ItemStack stack){
            CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.remove(SELECTION));
        }
    }

    private static boolean validSelection(ServerLevel level,CompoundTag selected){
        return selected.getString("Dimension").equals(level.dimension().location().toString())
                &&point(level,End.read(selected))!=null;
    }

    private static List<BlockPos> route(CompoundTag selected){
        var positions=selected.getLongArray("Route");
        return java.util.Arrays.stream(positions).limit(MAX_ROUTE).mapToObj(BlockPos::of).toList();
    }

    private static int readLane(CompoundTag tag){
        return tag.contains("Lane",Tag.TAG_INT)?Math.clamp(tag.getInt("Lane"),0,CableClamp.LANES-1):2;
    }

    private boolean occupied(BlockPos pos){
        for(int lane=0;lane<CableClamp.LANES;lane++)if(clamps.containsKey(new ClampLane(pos,lane)))return true;
        return false;
    }

    private void extend(ServerPlayer player,ItemStack stack,CompoundTag selected,End start,List<BlockPos> route,BlockPos next,int lane){
        if(!route.isEmpty()&&route.getLast().equals(next))return;
        if(route.size()>=MAX_ROUTE){EnergyStorage.hint(player,"wire.clamp_limit",MAX_ROUTE);return;}
        if(clamps.containsKey(new ClampLane(next,lane))||route.contains(next)){
            EnergyStorage.hint(player,"wire.clamp_lane");
            return;
        }
        boolean connected=route.isEmpty()?start.pos().distSqr(next)<=RANGE*RANGE:adjacent(route.getLast(),next);
        if(!connected){
            EnergyStorage.hint(player,route.isEmpty()?"wire.range":"wire.clamp_adjacent",RANGE);
            return;
        }
        long[] positions=java.util.stream.LongStream.concat(route.stream().mapToLong(BlockPos::asLong),
                java.util.stream.LongStream.of(next.asLong())).toArray();
        if(!route.isEmpty()){
            var direction=net.minecraft.core.Direction.fromDelta(next.getX()-route.getLast().getX(),
                    next.getY()-route.getLast().getY(),next.getZ()-route.getLast().getZ());
            if(direction!=null){
                if(!occupied(route.getLast()))CableClamp.align(player.serverLevel(),route.getLast(),direction.getAxis());
                if(!occupied(next))CableClamp.align(player.serverLevel(),next,direction.getAxis());
            }
        }
        selected.putLongArray("Route",positions);
        selected.putInt("Lane",lane);
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.put(SELECTION,selected));
        snapshot(player);
    }

    private static boolean adjacent(BlockPos a,BlockPos b){return a.distManhattan(b)==1;}

    static void cutAtBlock(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event){
        if(!wireTool(event.getItemStack()))return;
        if(editWire(event,event.getHitVec())){
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    static void cutInAir(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickItem event){
        if(!(event.getEntity() instanceof ServerPlayer player)||!wireTool(event.getItemStack()))return;
        if(player.pick(player.blockInteractionRange(),1,false) instanceof net.minecraft.world.phys.BlockHitResult hit&&editWire(event,hit)){
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    private static boolean wireTool(ItemStack stack){
        return stack.is(net.minecraft.world.item.Items.SHEARS)||stack.getItem() instanceof net.minecraft.world.item.DyeItem;
    }

    private static boolean editWire(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent event,
                               net.minecraft.world.phys.BlockHitResult hit){
        if(!(event.getEntity() instanceof ServerPlayer player)||Knockout.down(player))return false;
        var level=player.serverLevel();
        var graph=get(level);
        Link selected=null;
        if(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK){
            var pos=hit.getBlockPos();
            if(!pos.closerToCenterThan(player.getEyePosition(),player.blockInteractionRange()+.75))return false;
            var state=level.getBlockState(pos);
            int contact=portAt(level,state,hit);
            if(contact>=0)selected=graph.ports.get(new End(pos,contact));
            if(state.is(CableClamp.BLOCK.get()))selected=graph.clamps.get(new ClampLane(pos,CableClamp.laneAt(state,hit)));
        }
        if(selected==null)selected=graph.aimedWire(player,hit);
        if(selected==null)return false;
        if(event.getItemStack().getItem() instanceof net.minecraft.world.item.DyeItem dye){
            int color=dye.getDyeColor().getTextureDiffuseColor();
            if(color!=graph.colors.getOrDefault(selected,DEFAULT_COLOR)){
                graph.colors.put(selected,color);
                graph.setDirty();
                if(!player.isCreative())event.getItemStack().shrink(1);
                graph.snapshot(player);
                EnergyStorage.hint(player,"wire.dyed");
            }
            return true;
        }
        graph.remove(selected);
        graph.snapshot(player);
        if(!player.isCreative()){
            event.getItemStack().hurtAndBreak(1,player,net.minecraft.world.entity.LivingEntity.getSlotForHand(event.getHand()));
            player.getInventory().placeItemBackInInventory(new ItemStack(EnergyStorage.WIRE.get()));
        }
        level.playSound(null,player.blockPosition(),net.minecraft.sounds.SoundEvents.SHEEP_SHEAR,
                net.minecraft.sounds.SoundSource.BLOCKS,.35f,1);
        EnergyStorage.hint(player,"wire.removed");
        return true;
    }

    private Link aimedWire(ServerPlayer player,net.minecraft.world.phys.BlockHitResult hit){
        var level=player.serverLevel();
        Vec3 eye=player.getEyePosition(),look=player.getLookAngle();
        double nearest=player.blockInteractionRange();
        if(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK)
            nearest=Math.min(nearest,eye.distanceTo(hit.getLocation())+.04);
        Link result=null;
        for(var link:links){
            if(!link.route().isEmpty()||!link.a().pos().closerToCenterThan(eye,RANGE+nearest+1))continue;
            var start=point(level,link.a());
            var end=point(level,link.b());
            if(start==null||end==null)continue;
            Vec3 span=end.subtract(start);
            double sag=Math.min(.29,span.horizontalDistance()*.12);
            int samples=Math.max(2,(int)Math.ceil(span.length()/.085));
            for(int i=1;i<samples;i++){
                double fraction=i/(double)samples;
                var offset=start.add(span.scale(fraction)).add(0,-4*sag*fraction*(1-fraction),0).subtract(eye);
                double depth=offset.dot(look);
                if(depth<=0||depth>=nearest||offset.subtract(look.scale(depth)).lengthSqr()>.01)continue;
                result=link;
                nearest=depth;
            }
        }
        return result;
    }

    static void interact(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event){
        if(!event.getItemStack().is(EnergyStorage.WIRE.get()))return;
        InteractionResult result=WireItem.connect(event);
        if(result!=InteractionResult.PASS){
            event.setCancellationResult(result);
            event.setCanceled(true);
        }
    }

    private static Vec3 point(ServerLevel level,End end){
        if(!level.hasChunkAt(end.pos()))return null;
        var state=level.getBlockState(end.pos());
        if(state.is(EnergyStorage.BLOCK.get())&&end.port()>=0&&end.port()<EnergyStorage.CONTACTS){
            var point=EnergyStorage.contact(end.port());
            return EnergyStorage.facePoint(end.pos(),state,point.x,point.y,point.z-.006);
        }
        if(state.is(PhysicalRecycler.BLOCK.get())&&PhysicalRecycler.main(state,end.pos()).equals(end.pos())
                &&end.port()>=0&&end.port()<PhysicalRecycler.CONTACTS){
            var point=PhysicalRecycler.contact(end.port());
            return EnergyStorage.facePoint(end.pos(),state,point.x,point.y,point.z);
        }
        if(state.is(AuxiliaryDisplay.BLOCK.get())&&end.port()>=0&&end.port()<2){
            var contact=AuxiliaryDisplay.contact(end.port());
            return EnergyStorage.facePoint(end.pos(),state,contact.x,contact.y,contact.z);
        }
        if(state.is(CalibrationConsole.BLOCK.get())&&end.port()>=0&&end.port()<4){
            var contact=CalibrationConsole.contact(end.port());
            return EnergyStorage.facePoint(end.pos(),state,contact.x,contact.y,contact.z);
        }
        if(state.is(PowerCables.LOCKER.get()))return DeathLocker.contactAt(level,state,end.pos(),end.port());
        if(state.is(Vant.COMPUTER.get())&&end.port()==0)
            return EnergyStorage.facePoint(end.pos(),state,.25,.3125,.175);
        return null;
    }

    private void add(Link link){
        links.add(link);
        ports.put(link.a(),link);
        ports.put(link.b(),link);
        for(var clamp:link.route())clamps.put(new ClampLane(clamp,link.lane()),link);
        for(var end:List.of(link.a(),link.b()))
            neighbors.computeIfAbsent(end.pos(),pos->new java.util.LinkedHashSet<>()).add(link);
    }

    private void remove(Link link){
        links.remove(link);
        colors.remove(link);
        for(var clamp:link.route())clamps.remove(new ClampLane(clamp,link.lane()),link);
        for(var end:List.of(link.a(),link.b())){
            ports.remove(end,link);
            var adjacent=neighbors.get(end.pos());
            adjacent.remove(link);
            if(adjacent.isEmpty())neighbors.remove(end.pos());
        }
        setDirty();
    }

    void removeBlock(ServerLevel level,BlockPos pos){
        for(int lane=0;lane<CableClamp.LANES;lane++){
            var routed=clamps.get(new ClampLane(pos,lane));
            if(routed!=null){
                remove(routed);
                net.minecraft.world.level.block.Block.popResource(level,pos,new ItemStack(EnergyStorage.WIRE.get()));
            }
        }
        for(var link:List.copyOf(neighbors.getOrDefault(pos,Set.of()))){
            remove(link);
            net.minecraft.world.level.block.Block.popResource(level,pos,new ItemStack(EnergyStorage.WIRE.get()));
        }
    }

    Set<BlockPos> component(ServerLevel level,BlockPos origin,boolean powered){
        var result=new java.util.LinkedHashSet<BlockPos>();
        var pending=new ArrayDeque<BlockPos>();
        result.add(origin);
        pending.add(origin);
        while(!pending.isEmpty()&&result.size()<MAX_COMPONENT){
            var pos=pending.removeFirst();
            if(powered&&!level.hasChunkAt(pos))continue;
            var machine=powered?level.getBlockEntity(pos):null;
            if(powered&&machine instanceof EnergyStorage.Unit unit&&(!unit.enabled()||CalibrationEffects.broken(unit)))continue;
            for(var link:neighbors.getOrDefault(pos,Set.of())){
                var end=link.a().pos().equals(pos)?link.b():link.a();
                if((!powered||point(level,end)!=null)&&result.add(end.pos())){
                    pending.add(end.pos());
                    if(result.size()>=MAX_COMPONENT)break;
                }
            }
        }
        return result;
    }

    EnergyStorage.Unit source(ServerLevel level,BlockPos terminal){
        for(var pos:component(level,terminal,true)){
            if(level.getBlockEntity(pos) instanceof EnergyStorage.Unit storage&&storage.enabled()
                    &&!CalibrationEffects.broken(storage)&&storage.first()>=0)return storage;
        }
        return null;
    }

    int load(ServerLevel level,EnergyStorage.Unit storage){
        int count=0;
        for(var pos:component(level,storage.getBlockPos(),true)){
            if(level.getBlockEntity(pos) instanceof Vant.Machine terminal&&terminal.powered&&terminal.cell.isEmpty()
                    &&source(level,pos)==storage)count++;
        }
        return count;
    }

    boolean wired(BlockPos pos){return neighbors.containsKey(pos);}

    private record GridSupply(List<ItemStack> cells,EnergyStorage.Unit storage,Runnable update){
        int factor(){return storage==null?1:CalibrationEffects.factor(storage);}
        int reserve(){return storage==null?0:CalibrationEffects.reserve(storage);}
        int available(){return cells.stream().mapToInt(EnergyCell::remaining).sum()*factor()+reserve();}
        void spend(int amount){
            int remaining=amount-reserve();
            int charge=Math.ceilDiv(Math.max(0,remaining),factor());
            if(charge>0)EnergyCell.spend(cells,charge);
            if(storage!=null&&factor()>1)CalibrationEffects.reserve(storage,charge*factor()-remaining);
        }
    }

    boolean spend(ServerLevel level,BlockPos origin,int cost){
        var sources=new java.util.ArrayList<GridSupply>();
        for(var pos:component(level,origin,true)){
            var entity=level.getBlockEntity(pos);
            if(entity instanceof EnergyStorage.Unit unit&&unit.enabled()&&!CalibrationEffects.broken(unit)){
                var cells=new java.util.ArrayList<ItemStack>(EnergyStorage.SLOTS);
                for(int slot=0;slot<EnergyStorage.SLOTS;slot++)cells.add(unit.cell(slot));
                sources.add(new GridSupply(cells,unit,unit::sync));
            }else if(entity instanceof Vant.Machine terminal&&terminal.powered&&!CalibrationEffects.broken(terminal)){
                sources.add(new GridSupply(List.of(terminal.cell),null,terminal::syncAppearance));
            }
        }
        if(sources.stream().mapToInt(GridSupply::available).sum()<cost)return false;
        int remaining=cost;
        for(var source:sources){
            int amount=Math.min(remaining,source.available());
            if(amount==0)continue;
            source.spend(amount);
            remaining-=amount;
            source.update().run();
            if(remaining==0)break;
        }
        return true;
    }

    record DisplayStats(int energy,int capacity,int modules){
        float charge(){return capacity<=0?0:Math.clamp(energy/(float)capacity,0,1);}
    }

    DisplayStats displayStats(ServerLevel level,BlockPos origin){
        int energy=0,capacity=0,online=0,recyclers=0;
        for(var pos:component(level,origin,true)){
            if(pos.equals(origin)||!level.hasChunkAt(pos))continue;
            var entity=level.getBlockEntity(pos);
            if(entity==null||CalibrationEffects.broken(entity))continue;
            if(entity instanceof EnergyStorage.Unit storage&&storage.enabled()){
                int charge=CalibrationEffects.output(storage);
                energy+=charge;
                capacity+=EnergyStorage.SLOTS*EnergyCell.CAPACITY*CalibrationEffects.factor(storage);
                if(charge>0)online++;
            }else if(entity instanceof Vant.Machine terminal&&terminal.powered){
                energy+=EnergyCell.remaining(terminal.cell);
                capacity+=EnergyCell.CAPACITY;
                online++;
            }else if(entity instanceof PhysicalRecycler.Unit recycler&&recycler.grindingSince>=0){
                recyclers++;
            }else if(entity instanceof AuxiliaryDisplay.Unit screen&&screen.powered()){
                online++;
            }else if(entity instanceof CalibrationConsole.Unit console&&console.powered()){
                online++;
            }
        }
        return new DisplayStats(energy,capacity,energy==0?0:online+(energy>=15?recyclers:0));
    }

    record StorageStats(int count,int stored,int available,int recyclers,int displays,int calibrators){
        int capacity(){return count*EnergyStorage.SLOTS*EnergyCell.CAPACITY;}
    }

    StorageStats storageStats(ServerLevel level,BlockPos start){
        var supplied=component(level,start,true);
        int count=0,stored=0,available=0,recyclers=0,displays=0,calibrators=0;
        for(var pos:component(level,start,false)){
            if(!level.hasChunkAt(pos))continue;
            var device=level.getBlockEntity(pos);
            if(device instanceof PhysicalRecycler.Unit)recyclers++;
            if(device instanceof AuxiliaryDisplay.Unit)displays++;
            if(device instanceof CalibrationConsole.Unit)calibrators++;
            if(!(device instanceof EnergyStorage.Unit storage))continue;
            count++;
            int charge=storage.charge();
            stored+=charge;
            if(storage.enabled()&&!CalibrationEffects.broken(storage)&&supplied.contains(pos))available+=CalibrationEffects.output(storage);
        }
        return new StorageStats(count,stored,available,recyclers,displays,calibrators);
    }

    void snapshot(ServerPlayer player){
        var level=player.serverLevel();
        var rows=new ListTag();
        for(var hand:List.of(player.getMainHandItem(),player.getOffhandItem())){
            if(!hand.is(EnergyStorage.WIRE.get()))continue;
            var selected=hand.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound(SELECTION);
            if(!validSelection(level,selected))continue;
            var route=route(selected);
            if(!route.isEmpty())appendRoute(level,player.position(),rows,point(level,End.read(selected)),null,route,readLane(selected),DEFAULT_COLOR);
        }
        for(var link:links){
            int color=colors.getOrDefault(link,DEFAULT_COLOR);
            if(!link.route().isEmpty()){
                appendRoute(level,player.position(),rows,point(level,link.a()),point(level,link.b()),link.route(),link.lane(),color);
            }else if(link.a().pos().closerToCenterThan(player.position(),72)||link.b().pos().closerToCenterThan(player.position(),72)){
                addSpan(rows,point(level,link.a()),point(level,link.b()),color,false);
            }
            if(rows.size()>=MAX_VISIBLE)break;
        }
        var packet=new CompoundTag();
        packet.putBoolean("EnergyWires",true);
        packet.put("Links",rows);
        PacketDistributor.sendToPlayer(player,new Vant.View(packet));
    }

    private static void appendRoute(ServerLevel level,Vec3 viewer,ListTag rows,Vec3 start,Vec3 end,List<BlockPos> route,int lane,int color){
        Vec3 previous=start;
        for(var pos:route){
            Vec3 next=null;
            if(level.hasChunkAt(pos)&&pos.closerToCenterThan(viewer,74)){
                var state=level.getBlockState(pos);
                if(state.is(CableClamp.BLOCK.get()))next=CableClamp.cablePoint(pos,state,lane);
            }
            addSpan(rows,previous,next,color,true);
            if(rows.size()>=MAX_VISIBLE)return;
            previous=next;
        }
        addSpan(rows,previous,end,color,true);
    }

    private static void addSpan(ListTag rows,Vec3 a,Vec3 b,int color,boolean straight){
        if(a==null||b==null||rows.size()>=MAX_VISIBLE)return;
        var row=new CompoundTag();
        row.putInt("Color",color);
        row.putBoolean("Straight",straight);
        row.putDouble("Ax",a.x);row.putDouble("Ay",a.y);row.putDouble("Az",a.z);
        row.putDouble("Bx",b.x);row.putDouble("By",b.y);row.putDouble("Bz",b.z);
        rows.add(row);
    }

    private static EnergyWires read(CompoundTag tag,HolderLookup.Provider access){
        var graph=new EnergyWires();
        for(Tag item:tag.getList("Links",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;
            var a=End.read(row.getCompound("A"));
            var b=End.read(row.getCompound("B"));
            if(!a.pos().equals(b.pos())&&!graph.ports.containsKey(a)&&!graph.ports.containsKey(b)){
                var route=route(row);
                int lane=readLane(row);
                boolean valid=true;
                var unique=new java.util.HashSet<BlockPos>();
                for(int i=0;i<route.size();i++){
                    var pos=route.get(i);
                    if(!unique.add(pos)||graph.clamps.containsKey(new ClampLane(pos,lane))||(i>0&&!adjacent(route.get(i-1),pos))){
                        valid=false;
                        break;
                    }
                }
                if(!valid)continue;
                var link=new Link(a,b,route,lane);
                graph.add(link);
                if(row.contains("Color",Tag.TAG_INT))graph.colors.put(link,row.getInt("Color")&0xffffff);
            }
        }
        return graph;
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider access){
        var rows=new ListTag();
        for(var link:links){
            var row=new CompoundTag();
            row.put("A",link.a().write());
            row.put("B",link.b().write());
            if(!link.route().isEmpty()){
                row.putLongArray("Route",link.route().stream().mapToLong(BlockPos::asLong).toArray());
                row.putInt("Lane",link.lane());
            }
            if(colors.containsKey(link))row.putInt("Color",colors.get(link));
            rows.add(row);
        }
        tag.put("Links",rows);
        return tag;
    }
}
