package dev.raidstormfall;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.Util;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import java.util.UUID;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
final class VbotCellFitClient {
    private static final java.util.Map<BlockPos,RemoteCell> OBSERVED=new java.util.HashMap<>();
    private static net.minecraft.client.multiplayer.ClientLevel observedLevel;
    private static ItemStack model;
    private record RemoteCell(long token,UUID operator,boolean offhand,int slot,Vec3 from,Vec3 to,long updated){
        Vec3 position(long now){return from.lerp(to,Math.clamp((now-updated)/100d,0,1));}
    }

    private static BlockPos terminal;
    private static long token,opened,updated;
    private static CameraType priorCamera;
    private static InteractionHand hand;
    private static int slot;
    private static Vec3 from,to;
    private static int sent=-1, ticks;

    private VbotCellFitClient(){}

    static boolean active(){return terminal!=null;}
    static boolean at(BlockPos pos){return pos.equals(terminal);}
    static ItemStack cell(Minecraft mc){return mc.player==null?ItemStack.EMPTY:mc.player.getItemInHand(hand);}

    static ItemStack observedModel(){if(model==null)model=new ItemStack(RaidStormfall.ENERGY_CELL.get());return model;}

    static void observe(CompoundTag data){
        updateWorld();
        if(observedLevel==null)return;
        var pos=BlockPos.of(data.getLong("Pos"));
        long token=data.getLong("FitToken");
        var prior=OBSERVED.get(pos);
        if(data.getBoolean("End")){
            if(prior!=null&&prior.token()==token)OBSERVED.remove(pos);
            return;
        }
        if(!data.hasUUID("Operator"))return;
        long now=Util.getMillis();
        var next=position(data);
        var from=prior!=null&&prior.token()==token?prior.position(now):next;
        OBSERVED.put(pos,new RemoteCell(token,data.getUUID("Operator"),data.getBoolean("Offhand"),data.getInt("Slot"),from,next,now));
    }

    static int slot(){return slot;}
    static int observedSlot(BlockPos pos){
        updateWorld();
        var view=OBSERVED.get(pos);
        return view==null?-1:view.slot();
    }

    static Vec3 observedPosition(BlockPos pos){
        updateWorld();
        var view=OBSERVED.get(pos);
        return view==null?null:view.position(Util.getMillis());
    }

    static boolean hidesHeldCell(Player player,HumanoidArm arm){
        updateWorld();
        boolean offhand=arm!=player.getMainArm();
        if(player==Minecraft.getInstance().player&&active())return offhand==(hand==InteractionHand.OFF_HAND);
        for(var entry:OBSERVED.entrySet()){
            var view=entry.getValue();
            if(view.offhand()==offhand&&view.operator().equals(player.getUUID())
                    &&observedLevel!=null&&observedLevel.getBlockEntity(entry.getKey())!=null
                    &&VbotCellFit.cell(observedLevel.getBlockEntity(entry.getKey()),view.slot()).isEmpty())return true;
        }
        return false;
    }

    private static void updateWorld(){
        var level=Minecraft.getInstance().level;
        if(level!=observedLevel){OBSERVED.clear();observedLevel=level;}
    }

    static void receive(CompoundTag data){
        var mc=Minecraft.getInstance();
        if(mc.player==null)return;
        if(data.getBoolean("Start")){
            restore();
            terminal=BlockPos.of(data.getLong("Pos"));
            token=data.getLong("FitToken");
            slot=data.getInt("Slot");
            hand=data.getBoolean("Offhand")?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND;
            priorCamera=mc.options.getCameraType();
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            opened=Util.getMillis();
            from=to=position(data);
            updated=opened;
            sent=-1;ticks=0;
        }else if(active()&&data.getLong("FitToken")==token){
            if(data.getBoolean("End"))restore();
            else{
                from=position();
                to=position(data);
                updated=Util.getMillis();
            }
        }
    }

    private static Vec3 position(CompoundTag packet){return new Vec3(packet.getDouble("X"),packet.getDouble("Y"),packet.getDouble("Z"));}

    static Vec3 position(){return from.lerp(to,Math.clamp((Util.getMillis()-updated)/100d,0,1));}

    static VbotVisuals.ViewPoint camera(Vec3 eye,float yaw,float pitch){
        var level=Minecraft.getInstance().level;
        if(!active()||level==null)return null;
        var block=level.getBlockState(terminal);
        boolean top=block.is(PhysicalRecycler.BLOCK.get());
        if(!top&&!block.is(Vant.COMPUTER.get())&&!block.is(EnergyStorage.BLOCK.get()))return null;
        var front=block.getValue(BlockStateProperties.HORIZONTAL_FACING);
        var side=Vec3.atLowerCornerOf(front.getClockWise().getNormal());
        var normal=Vec3.atLowerCornerOf(front.getNormal());
        var center=Vec3.atCenterOf(terminal).add(side.scale(-.25)).add(normal.scale(.319)).add(0,-.1875,0);
        if(block.is(EnergyStorage.BLOCK.get())&&slot>=0&&slot<EnergyStorage.SLOTS){
            var socket=EnergyStorage.socket(slot);
            center=EnergyStorage.facePoint(terminal,block,socket.x,socket.y,socket.z);
        }
        if(top&&slot>=0&&slot<PhysicalRecycler.SLOTS){
            var socket=PhysicalRecycler.socket(slot);
            center=EnergyStorage.facePoint(terminal,block,socket.x,socket.y,socket.z);
        }
        var nearby=top?center.add(normal.scale(.16)).add(0,.69,0):center.add(normal.scale(.64)).add(0,.1,0);
        float progress=(float)Mth.smoothstep(Math.clamp((Util.getMillis()-opened)/350d,0,1));
        return new VbotVisuals.ViewPoint(eye.lerp(nearby,progress),
                Mth.rotLerp(progress,yaw,front.getOpposite().toYRot()),Mth.lerp(progress,pitch,top?76:8));
    }

    @SubscribeEvent static void tick(ClientTickEvent.Post event){
        updateWorld();
        long now=Util.getMillis();
        OBSERVED.values().removeIf(entry->now-entry.updated()>1500);
        if(!active())return;
        var mc=Minecraft.getInstance();
        if(mc.level==null||mc.player==null){restore();return;}
        if(mc.screen!=null||InputConstants.isKeyDown(mc.getWindow().getWindow(),GLFW.GLFW_KEY_ESCAPE)
                ||Util.getMillis()-updated>2200){
            send(0,true);
            restore();
            return;
        }
        ticks++;
        if(ticks%40==1)mc.player.displayClientMessage(UiText.component("vant.cell_fit_controls"),true);
        var options=mc.options;
        int keys=(options.keyUp.isDown()?VbotCellFit.UP:0)|(options.keyDown.isDown()?VbotCellFit.DOWN:0)
                |(options.keyLeft.isDown()?VbotCellFit.LEFT:0)|(options.keyRight.isDown()?VbotCellFit.RIGHT:0)
                |(options.keyJump.isDown()?VbotCellFit.PUSH:0);
        if(keys!=sent||ticks%5==0){send(keys,false);sent=keys;}
    }

    @SubscribeEvent static void movement(MovementInputUpdateEvent event){
        if(!active()||event.getEntity()!=Minecraft.getInstance().player)return;
        var input=event.getInput();
        input.leftImpulse=input.forwardImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=false;
    }

    @SubscribeEvent static void interaction(InputEvent.InteractionKeyMappingTriggered event){
        if(active()){
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent static void logout(ClientPlayerNetworkEvent.LoggingOut event){OBSERVED.clear();observedLevel=null;restore();}

    private static void send(int keys,boolean cancel){
        var data=new CompoundTag();
        data.putBoolean("CellFit",true);
        data.putLong("FitToken",token);
        data.putInt("Keys",keys);
        data.putBoolean("Cancel",cancel);
        PacketDistributor.sendToServer(new Vant.Action(data));
    }

    private static void restore(){
        if(priorCamera!=null)Minecraft.getInstance().options.setCameraType(priorCamera);
        priorCamera=null;
        terminal=null;
    }
}
