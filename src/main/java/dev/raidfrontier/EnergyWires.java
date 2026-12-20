package dev.raidfrontier;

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
    private static final int MAX_COMPONENT=128, MAX_VISIBLE=256;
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
    private record Link(End a,End b){}
    private final Set<Link> links=new java.util.LinkedHashSet<>();
    private final java.util.Map<Link,Integer> colors=new HashMap<>();
    private static final int DEFAULT_COLOR=0x323136;

    private static int portAt(net.minecraft.world.level.block.state.BlockState state,BlockHitResult hit){
        if(state.is(EnergyStorage.BLOCK.get()))return EnergyStorage.contactAt(state,hit);
        if(state.is(PhysicalRecycler.BLOCK.get()))return PhysicalRecycler.contactAt(state,hit);
        return Vant.Computer.energyWirePort(state,hit)?0:-1;
    }
    private final java.util.Map<End,Link> ports=new HashMap<>();
    private final java.util.Map<BlockPos,Set<Link>> neighbors=new HashMap<>();

    static EnergyWires get(ServerLevel level){return level.getDataStorage().computeIfAbsent(FACTORY,"stormfall_energy_wires");}

    static final class WireItem extends Item {
        WireItem(){super(new Properties());}
        static InteractionResult connect(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event){
            var level=event.getLevel();
            var pos=event.getPos();
            var state=level.getBlockState(pos);
            int port=portAt(state,event.getHitVec());
            if(port<0)return InteractionResult.PASS;
            if(event.getEntity() instanceof ServerPlayer player&&level instanceof ServerLevel server){
                var stack=event.getItemStack();
                var graph=get(server);
                var end=new End(pos,port);
                if(player.isShiftKeyDown()){
                    clear(stack);
                    return InteractionResult.CONSUME;
                }
                var custom=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound(SELECTION);
                if(!custom.getString("Dimension").equals(server.dimension().location().toString())
                        ||point(server,End.read(custom))==null){
                    if(graph.ports.containsKey(end)){EnergyStorage.hint(player,"wire.occupied");return InteractionResult.CONSUME;}
                    var start=end.write();
                    start.putString("Dimension",server.dimension().location().toString());
                    CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.put(SELECTION,start));
                    EnergyStorage.hint(player,"wire.first");
                    return InteractionResult.CONSUME;
                }
                var start=End.read(custom);
                if(start.equals(end)){clear(stack);return InteractionResult.CONSUME;}
                if(start.pos().equals(pos)||start.pos().distSqr(pos)>RANGE*RANGE){
                    EnergyStorage.hint(player,"wire.range",RANGE);
                    return InteractionResult.CONSUME;
                }
                if(graph.ports.containsKey(start)||graph.ports.containsKey(end)){
                    EnergyStorage.hint(player,"wire.occupied");return InteractionResult.CONSUME;
                }
                var connected=graph.component(server,start.pos(),false);
                if(!connected.contains(pos)&&connected.size()+graph.component(server,pos,false).size()>MAX_COMPONENT){
                    EnergyStorage.hint(player,"wire.limit");return InteractionResult.CONSUME;
                }
                graph.add(new Link(start,end));
                graph.setDirty();
                clear(stack);
                if(!player.isCreative())stack.shrink(1);
                EnergyStorage.hint(player,"wire.connected");
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        private static void clear(ItemStack stack){
            CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.remove(SELECTION));
        }
    }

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
            int contact=portAt(state,hit);
            if(contact>=0)selected=graph.ports.get(new End(pos,contact));
        }
        if(selected==null)selected=graph.aimedWire(player,hit);
        if(selected==null)return false;
        if(event.getItemStack().getItem() instanceof net.minecraft.world.item.DyeItem dye){
            int color=dye.getDyeColor().getTextureDiffuseColor();
            if(color!=graph.colors.getOrDefault(selected,DEFAULT_COLOR)){
                graph.colors.put(selected,color);
                graph.setDirty();
                if(!player.isCreative())event.getItemStack().shrink(1);
                EnergyStorage.hint(player,"wire.dyed");
            }
            return true;
        }
        graph.remove(selected);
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
            if(!link.a().pos().closerToCenterThan(eye,RANGE+nearest+1))continue;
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
        if(state.is(Vant.COMPUTER.get())&&end.port()==0)
            return EnergyStorage.facePoint(end.pos(),state,.25,.3125,.175);
        return null;
    }

    private void add(Link link){
        links.add(link);
        ports.put(link.a(),link);
        ports.put(link.b(),link);
        for(var end:List.of(link.a(),link.b()))
            neighbors.computeIfAbsent(end.pos(),pos->new java.util.LinkedHashSet<>()).add(link);
    }

    private void remove(Link link){
        links.remove(link);
        colors.remove(link);
        for(var end:List.of(link.a(),link.b())){
            ports.remove(end,link);
            var adjacent=neighbors.get(end.pos());
            adjacent.remove(link);
            if(adjacent.isEmpty())neighbors.remove(end.pos());
        }
        setDirty();
    }

    void removeBlock(ServerLevel level,BlockPos pos){
        for(var link:List.copyOf(neighbors.getOrDefault(pos,Set.of()))){
            remove(link);
            net.minecraft.world.level.block.Block.popResource(level,pos,new ItemStack(EnergyStorage.WIRE.get()));
        }
    }

    private Set<BlockPos> component(ServerLevel level,BlockPos origin,boolean powered){
        var result=new java.util.LinkedHashSet<BlockPos>();
        var pending=new ArrayDeque<BlockPos>();
        result.add(origin);
        pending.add(origin);
        while(!pending.isEmpty()&&result.size()<MAX_COMPONENT){
            var pos=pending.removeFirst();
            if(powered&&!level.hasChunkAt(pos))continue;
            var machine=powered?level.getBlockEntity(pos):null;
            if(powered&&machine instanceof EnergyStorage.Unit unit&&!unit.enabled())continue;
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
            if(level.getBlockEntity(pos) instanceof EnergyStorage.Unit storage&&storage.enabled()&&storage.first()>=0)return storage;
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

    boolean spend(ServerLevel level,BlockPos origin,int cost){
        var sources=new java.util.ArrayList<ItemStack>();
        var updates=new java.util.ArrayList<Runnable>();
        for(var pos:component(level,origin,true)){
            var entity=level.getBlockEntity(pos);
            if(entity instanceof EnergyStorage.Unit unit&&unit.enabled()){
                for(int slot=0;slot<EnergyStorage.SLOTS;slot++)sources.add(unit.cell(slot));
                updates.add(unit::sync);
            }else if(entity instanceof Vant.Machine terminal&&terminal.powered){
                sources.add(terminal.cell);
                updates.add(terminal::syncAppearance);
            }
        }
        if(!EnergyCell.spend(sources,cost))return false;
        updates.forEach(Runnable::run);
        return true;
    }

    record StorageStats(int count,int stored,int available,int recyclers){
        int capacity(){return count*EnergyStorage.SLOTS*EnergyCell.CAPACITY;}
    }

    StorageStats storageStats(ServerLevel level,BlockPos start){
        var supplied=component(level,start,true);
        int count=0,stored=0,available=0,recyclers=0;
        for(var pos:component(level,start,false)){
            if(!level.hasChunkAt(pos))continue;
            var device=level.getBlockEntity(pos);
            if(device instanceof PhysicalRecycler.Unit)recyclers++;
            if(!(device instanceof EnergyStorage.Unit storage))continue;
            count++;
            int charge=storage.charge();
            stored+=charge;
            if(storage.enabled()&&supplied.contains(pos))available+=charge;
        }
        return new StorageStats(count,stored,available,recyclers);
    }

    void snapshot(ServerPlayer player){
        var level=player.serverLevel();
        var rows=new ListTag();
        for(var link:links){
            if(!link.a().pos().closerToCenterThan(player.position(),72)&&!link.b().pos().closerToCenterThan(player.position(),72))continue;
            var a=point(level,link.a());
            var b=point(level,link.b());
            if(a==null||b==null)continue;
            var row=new CompoundTag();
            row.putInt("Color",colors.getOrDefault(link,DEFAULT_COLOR));
            row.putDouble("Ax",a.x);row.putDouble("Ay",a.y);row.putDouble("Az",a.z);
            row.putDouble("Bx",b.x);row.putDouble("By",b.y);row.putDouble("Bz",b.z);
            rows.add(row);
            if(rows.size()>=MAX_VISIBLE)break;
        }
        var packet=new CompoundTag();
        packet.putBoolean("EnergyWires",true);
        packet.put("Links",rows);
        PacketDistributor.sendToPlayer(player,new Vant.View(packet));
    }

    private static EnergyWires read(CompoundTag tag,HolderLookup.Provider access){
        var graph=new EnergyWires();
        for(Tag item:tag.getList("Links",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;
            var a=End.read(row.getCompound("A"));
            var b=End.read(row.getCompound("B"));
            if(!a.pos().equals(b.pos())&&!graph.ports.containsKey(a)&&!graph.ports.containsKey(b)){
                var link=new Link(a,b);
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
            if(colors.containsKey(link))row.putInt("Color",colors.get(link));
            rows.add(row);
        }
        tag.put("Links",rows);
        return tag;
    }
}
