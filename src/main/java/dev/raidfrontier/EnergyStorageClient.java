package dev.raidfrontier;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=RaidFrontier.ID,value=Dist.CLIENT)
final class EnergyStorageClient {
    record Span(Vec3 start,Vec3 end,int color){}
    private record Gesture(long token,float pitch,float start,float position,int quietTicks,BlockPos pos,ClientLevel world){}
    private record LeverRender(float from,float to,long changed){
        float position(long now){
            float t=Math.clamp((now-changed)/120f,0f,1f);
            return from+(to-from)*t*t*(3-2*t);
        }
    }
    private static final java.util.Map<EnergyStorage.Unit,LeverRender> LEVERS=new java.util.WeakHashMap<>();
    private static final List<ModelResourceLocation> LEVER_MODELS=java.util.stream.IntStream.range(0,3)
            .mapToObj(index->new ModelResourceLocation(ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,
                    "block/energy_storage_lever_"+index),"standalone")).toList();
    private static Gesture gesture;
    private static List<Span> spans=List.of();
    private static ClientLevel wireLevel;
    private EnergyStorageClient(){}

    static void wires(CompoundTag state){
        wireLevel=Minecraft.getInstance().level;
        var next=new ArrayList<Span>();
        for(Tag item:state.getList("Links",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;
            next.add(new Span(new Vec3(row.getDouble("Ax"),row.getDouble("Ay"),row.getDouble("Az")),
                    new Vec3(row.getDouble("Bx"),row.getDouble("By"),row.getDouble("Bz")),row.getInt("Color")));
        }
        spans=List.copyOf(next);
    }
    static List<Span> wires(){
        if(wireLevel!=Minecraft.getInstance().level){spans=List.of();wireLevel=null;}
        return spans;
    }
    static void receive(CompoundTag state){
        var client=Minecraft.getInstance();
        if(client.player==null)return;
        long token=state.getLong("Token");
        if(state.getBoolean("StorageLever")){
            float start=state.getFloat("Progress");
            gesture=new Gesture(token,state.getFloat("Pitch"),start,start,0,BlockPos.of(state.getLong("Pos")),client.level);
            client.player.displayClientMessage(UiText.component("storage.lever_drag"),true);
        }
    }

    @SubscribeEvent static void tick(ClientTickEvent.Post event){
        var action=gesture;
        if(action==null)return;
        var client=Minecraft.getInstance();
        if(client.player==null||client.level!=action.world()){gesture=null;return;}
        boolean held=client.screen==null&&client.options.keyUse.isDown()
                &&action.pos().closerToCenterThan(client.player.position(),5);
        float position=held?Math.clamp(action.start()+(action.pitch()-client.player.getXRot())/14f,0f,1f):action.position();
        boolean moved=Math.abs(position-action.position())>=.004f
                ||position!=action.position()&&(position==0f||position==1f);
        int silence=action.quietTicks()+1;
        if(!held||moved||silence>=8){
            var packet=new CompoundTag();
            packet.putBoolean("StorageAction",true);
            packet.putLong("Token",action.token());
            packet.putFloat("Progress",position);
            packet.putBoolean("Finish",!held);
            PacketDistributor.sendToServer(new Vant.Action(packet));
            silence=0;
        }
        gesture=held?new Gesture(action.token(),action.pitch(),action.start(),silence==0?position:action.position(),
                silence,action.pos(),action.world()):null;
    }

    @EventBusSubscriber(modid=RaidFrontier.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void registerModels(ModelEvent.RegisterAdditional event){
            for(var model:LEVER_MODELS)event.register(model);
        }

        @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event){
            event.registerBlockEntityRenderer(EnergyStorage.ENTITY.get(),context->EnergyStorageClient::draw);
        }
    }
    private static void drawLever(EnergyStorage.Unit storage,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        var client=Minecraft.getInstance();
        var state=storage.getBlockState();
        var model=client.getModelManager().getModel(LEVER_MODELS.get(state.getValue(Vant.Computer.SKIN)));
        long now=Util.getMillis();
        float target=storage.leverPosition();
        var movement=LEVERS.get(storage);
        if(movement==null){
            movement=new LeverRender(target,target,now);
            LEVERS.put(storage,movement);
        }else if(movement.to()!=target){
            movement=new LeverRender(movement.position(now),target,now);
            LEVERS.put(storage,movement);
        }
        pose.pushPose();
        pose.translate(.25,11/16d,.497);
        pose.mulPose(Axis.XP.rotationDegrees((movement.position(now)-.5f)*60));
        pose.translate(-.25,-11/16d,-.497);
        client.getBlockRenderer().getModelRenderer().renderModel(pose.last(),buffers.getBuffer(RenderType.cutout()),
                state,model,1,1,1,light,overlay);
        pose.popPose();
    }

    private static void draw(EnergyStorage.Unit storage,float partial,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        var client=Minecraft.getInstance();
        var pos=storage.getBlockPos();
        pose.pushPose();
        pose.translate(.5,0,.5);
        var facing=storage.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.getOpposite().toYRot()));
        pose.translate(-.5,0,-.5);
        int frontLight=net.minecraft.client.renderer.LevelRenderer.getLightColor(storage.getLevel(),pos.relative(facing));
        drawLever(storage,pose,buffers,frontLight,overlay);
        for(int i=0;i<EnergyStorage.SLOTS;i++){
            ItemStack cell=storage.cell(i);
            Vec3 offset=new Vec3(0,0,VbotCellFit.SEATED);
            if(cell.isEmpty()&&VbotCellFitClient.at(pos)&&VbotCellFitClient.slot()==i){
                cell=VbotCellFitClient.cell(client);
                offset=VbotCellFitClient.position();
            }else if(cell.isEmpty()&&VbotCellFitClient.observedSlot(pos)==i){
                cell=VbotCellFitClient.observedModel();
                offset=VbotCellFitClient.observedPosition(pos);
            }
            if(cell.isEmpty()||offset==null)continue;
            var socket=EnergyStorage.socket(i);
            pose.pushPose();
            pose.translate(socket.x-offset.x,socket.y+offset.y,socket.z-.166+offset.z);
            pose.mulPose(Axis.XP.rotationDegrees(90));
            pose.scale(.8f,.8f,.8f);
            client.getItemRenderer().renderStatic(cell,ItemDisplayContext.NONE,frontLight,OverlayTexture.NO_OVERLAY,
                    pose,buffers,storage.getLevel(),pos.hashCode()+i);
            pose.popPose();
        }
        pose.popPose();
    }
}
