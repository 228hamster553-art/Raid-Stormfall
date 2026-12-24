package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
final class PhysicalRecyclerClient {
    private static boolean holding,waitRelease;
    private static long token;
    private static int delay;
    private PhysicalRecyclerClient(){}

    static void receive(CompoundTag data){
        holding=!data.getBoolean("Finish");
        token=data.getLong("Token");
        if(!holding)waitRelease=true;
        delay=0;
    }

    @SubscribeEvent static void tick(ClientTickEvent.Post event){
        var client=Minecraft.getInstance();
        if(client.player==null){holding=false;waitRelease=false;return;}
        boolean held=client.screen==null&&client.options.keyUse.isDown();
        if(!held)waitRelease=false;
        if(!holding)return;
        if(!held||waitRelease||delay++%3==0){
            var data=new CompoundTag();
            data.putBoolean("RecyclerInput",true);
            data.putLong("Token",token);
            data.putBoolean("Held",held&&!waitRelease);
            PacketDistributor.sendToServer(new Vant.Action(data));
        }
        if(!held)holding=false;
    }

    @SubscribeEvent static void interaction(InputEvent.InteractionKeyMappingTriggered event){
        if(!event.isUseItem())return;
        if(holding||waitRelease){
            event.setSwingHand(false);
            event.setCanceled(true);
            return;
        }
        var client=Minecraft.getInstance();
        if(client.level!=null&&client.hitResult instanceof BlockHitResult hit){
            var state=client.level.getBlockState(hit.getBlockPos());
            if(state.is(PhysicalRecycler.BLOCK.get())&&PhysicalRecycler.hitsButton(state,hit))event.setSwingHand(false);
        }
    }

    private static ModelResourceLocation rollerModel(int skin,int roller){
        return new ModelResourceLocation(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,
                "block/recycler_roller_"+skin+"_"+roller),"standalone");
    }

    @SubscribeEvent static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event){
        holding=false;
        waitRelease=false;
    }

    @EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void registerModels(ModelEvent.RegisterAdditional event){
            for(int skin=0;skin<MachineFinishes.COUNT;skin++)for(int roller=0;roller<2;roller++)event.register(rollerModel(skin,roller));
        }
        @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event){
            event.registerBlockEntityRenderer(PhysicalRecycler.ENTITY.get(),context->new Renderer());
        }
    }

    private static final class Renderer implements net.minecraft.client.renderer.blockentity.BlockEntityRenderer<PhysicalRecycler.Unit> {
        @Override public AABB getRenderBoundingBox(PhysicalRecycler.Unit recycler){
            var pos=recycler.getBlockPos();
            return new AABB(pos).inflate(1.05,1,1.05);
        }
        @Override public void render(PhysicalRecycler.Unit recycler,float partial,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
            var client=Minecraft.getInstance();
            var pos=recycler.getBlockPos();
            pose.pushPose();
            pose.translate(.5,0,.5);
            var facing=recycler.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
            pose.mulPose(Axis.YP.rotationDegrees(-facing.getOpposite().toYRot()));
            pose.translate(-.5,0,-.5);
            int topLight=net.minecraft.client.renderer.LevelRenderer.getLightColor(recycler.getLevel(),pos.above());
            long start=recycler.grindingSince;
            float elapsed=start<0?0:Math.max(0,recycler.getLevel().getGameTime()-start+partial);
            drawRollers(recycler,elapsed,pose,buffers,topLight,overlay);
            drawInput(recycler,elapsed/RecyclerControl.HOLD,pose,buffers,topLight);
            item(recycler,recycler.disc,new Vec3(4/16d,15.55/16d,8.5/16d),ItemDisplayContext.NONE,
                    1,180,0,pose,buffers,topLight);
            for(int i=0;i<PhysicalRecycler.SLOTS;i++){
                ItemStack cell=recycler.cell(i);
                Vec3 offset=new Vec3(0,0,VbotCellFit.SEATED);
                if(cell.isEmpty()&&VbotCellFitClient.at(pos)&&VbotCellFitClient.slot()==i){
                    cell=VbotCellFitClient.cell(client);
                    offset=VbotCellFitClient.position();
                }else if(cell.isEmpty()&&VbotCellFitClient.observedSlot(pos)==i){
                    cell=VbotCellFitClient.observedModel();
                    offset=VbotCellFitClient.observedPosition(pos);
                }
                if(cell.isEmpty()||offset==null)continue;
                var socket=PhysicalRecycler.socket(i);
                item(recycler,cell,socket.add(-offset.x,.105-offset.z*.64,-offset.y),ItemDisplayContext.NONE,.8f,0,0,pose,buffers,topLight);
            }
            pose.popPose();
        }

        private static void drawInput(PhysicalRecycler.Unit recycler,float progress,PoseStack pose,MultiBufferSource buffers,int light){
            var stack=recycler.input;
            if(stack.isEmpty())return;
            var renderer=Minecraft.getInstance().getItemRenderer();
            boolean solid=renderer.getModel(stack,recycler.getLevel(),null,0).isGui3d();
            int copies=stack.getCount()>=32?3:stack.getCount()>=8?2:1;
            for(int i=0;i<copies;i++){
                double offset=(i-(copies-1)*.5)*.21;
                float delay=i*.14f;
                float travel=Mth.clamp((progress-delay)/(.98f-delay),0,1);
                if(travel>=1)continue;
                float depth=travel*travel*(2-travel);
                float scale=(solid?.19f:.21f)*(1-depth*.48f);
                var point=new Vec3(19/16d+offset*(1-depth*.22),
                        (solid?12/16d:11.85/16)-depth*3.1/16,7/16d+depth*2.35/16);
                item(recycler,stack,point,ItemDisplayContext.NONE,scale,
                        (solid?-14:45)+depth*64,(float)(offset*28)+depth*22,pose,buffers,light);
            }
        }

        private static void drawRollers(PhysicalRecycler.Unit recycler,float elapsed,PoseStack pose,
                                        MultiBufferSource buffers,int light,int overlay){
            var client=Minecraft.getInstance();
            var state=recycler.getBlockState();
            int skin=state.getValue(MachineFinishes.SKIN);
            float angle=elapsed*18;
            for(int roller=0;roller<2;roller++){
                double y=(roller==0?12.5:9.5)/16,z=(roller==0?8.5:5.5)/16;
                pose.pushPose();
                pose.translate(0,y,z);
                pose.mulPose(Axis.XP.rotationDegrees(roller==0?-angle:angle));
                pose.translate(0,-y,-z);
                var model=client.getModelManager().getModel(rollerModel(skin,roller));
                client.getBlockRenderer().getModelRenderer().renderModel(pose.last(),buffers.getBuffer(RenderType.cutout()),
                        state,model,1,1,1,light,overlay);
                pose.popPose();
            }
        }

        private static void item(PhysicalRecycler.Unit recycler,ItemStack stack,Vec3 point,ItemDisplayContext display,
                                 float scale,float pitch,float yaw,PoseStack pose,MultiBufferSource buffers,int light){
            if(stack.isEmpty())return;
            pose.pushPose();
            pose.translate(point.x,point.y,point.z);
            if(yaw!=0)pose.mulPose(Axis.YP.rotationDegrees(yaw));
            if(pitch!=0)pose.mulPose(Axis.XP.rotationDegrees(pitch));
            pose.scale(scale,scale,scale);
            Minecraft.getInstance().getItemRenderer().renderStatic(stack,display,
                    light,OverlayTexture.NO_OVERLAY,pose,buffers,recycler.getLevel(),recycler.getBlockPos().hashCode());
            pose.popPose();
        }
    }
}
