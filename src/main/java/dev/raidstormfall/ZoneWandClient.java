package dev.raidstormfall;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
final class ZoneWandClient {
    private static final double RANGE=155;
    private static final int DASH_SHADOW=0x5D0813;
    private static final int DASH_RED=0xEC1024;
    private static final int DASH_HIGHLIGHT=0xFA272F;
    private static ClientLevel previewLevel,warningLevel;
    private static CompoundTag preview=new CompoundTag();
    private static List<AABB> warnings=List.of();
    private record Region(AABB box,int color,boolean draft,boolean off) {}

    static void receive(CompoundTag view){
        var client=Minecraft.getInstance();
        if(client.level==null||client.player==null||!view.getString("World").equals(ZoneWands.world(client.player)))return;
        if(view.getBoolean("Editor")){
            ZoneWandScreen.receive(view);
        }else{
            previewLevel=client.level;
            preview=view;
        }
    }

    static void warnings(MissileZoneBorders packet){
        var level=Minecraft.getInstance().level;
        if(level!=null&&packet.dimension().equals(level.dimension().location().toString())){
            warningLevel=level;
            warnings=packet.boxes();
        }
    }

    private static boolean shows(Minecraft mc){
        return mc.player!=null&&mc.level==previewLevel&&ZoneWands.held(mc.player)!=null
                &&ZoneWands.held(mc.player).ordinal()==preview.getInt("Kind")
                &&preview.getString("World").equals(ZoneWands.world(mc.player));
    }

    @SubscribeEvent public static void input(net.neoforged.neoforge.client.event.InputEvent.InteractionKeyMappingTriggered event){
        var client=Minecraft.getInstance();
        if(client.player==null||client.screen!=null)return;
        var player=client.player;
        var kind=ZoneWands.held(player);
        if(kind==null||!event.isAttack()&&!event.isUseItem())return;
        if(!player.getMainHandItem().isEmpty()&&!(player.getMainHandItem().getItem() instanceof ZoneWands.Wand))return;
        if(event.isUseItem()&&event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND)return;
        boolean sneaking=client.options.keyShift.isDown()||player.isShiftKeyDown();
        boolean editor=event.isUseItem()&&sneaking;
        event.setCanceled(true);
        event.setSwingHand(false);
        if(!editor&&kind==ZoneWands.Kind.DEBUG)return;
        var data=new CompoundTag();
        data.putString("World",ZoneWands.world(player));
        if(!editor&&!sneaking&&client.hitResult instanceof BlockHitResult hit&&hit.getType()==HitResult.Type.BLOCK)
            data.putLong("Pos",hit.getBlockPos().asLong());
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(new ZoneWands.Edit(kind.ordinal(),
                editor?"editor":event.isAttack()?"corner_a":"corner_b",data));
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event){
        var mc=Minecraft.getInstance();
        if(mc.options.hideGui||!shows(mc)||mc.screen!=null)return;
        var kind=ZoneWands.held(mc.player);
        if(kind==ZoneWands.Kind.DEBUG)return;
        CompoundTag draft=null;
        for(var raw:preview.getList("Preview",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)raw;
            if(row.getBoolean("Draft")){draft=row;break;}
        }
        var g=event.getGuiGraphics();
        var action=UiText.component("zonewand.hotkeys");
        int x=9,y=g.guiHeight()-35;
        g.fill(x-4,y-4,x+mc.font.width(action)+4,y+12,0xBB131C20);
        g.drawString(mc.font,action,x,y,0xFF000000|kind.color,false);
        if(draft!=null){
            boolean hasA=draft.contains("A",Tag.TAG_LONG),hasB=draft.contains("B",Tag.TAG_LONG);
            var info=UiText.component("zonewand.corner_ready",hasA?"A":"B");
            if(hasA&&hasB){
                AABB box=selection(draft);
                var pos=mc.player.position();
                String key=box.contains(pos)?"zonewand.size_inside":"zonewand.size";
                info=UiText.component(key,(long)box.getXsize(),(long)box.getYsize(),(long)box.getZsize());
            }
            g.fill(x-4,y-17,x+mc.font.width(info)+4,y-4,0xBB131C20);
            g.drawString(mc.font,info,x,y-14,0xFFE2ECEB,false);
        }
    }

    private static long[] repairs=new long[0];
    private static ClientLevel repairWorld;
    private static long repairUntil;

    static void repairMarks(long[] marks){
        repairWorld=Minecraft.getInstance().level;
        repairs=marks;
        repairUntil=System.nanoTime()+1_300_000_000L;
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        var mc=Minecraft.getInstance();
        if(mc.level==null)return;
        if(warningLevel!=mc.level)warnings=List.of();
        boolean show=shows(mc);
        boolean showRepairs=repairWorld==mc.level&&System.nanoTime()<repairUntil&&repairs.length>0;
        if(!show&&!showRepairs&&warnings.isEmpty())return;
        Vec3 camera=event.getCamera().getPosition();
        var boxes=new ArrayList<Region>();
        var corners=new ArrayList<Region>();
        if(show)for(var raw:preview.getList("Preview",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)raw;
            boolean draft=row.getBoolean("Draft");
            if(row.contains("A",Tag.TAG_LONG)&&row.contains("B",Tag.TAG_LONG)){
                var box=selection(row);
                if(box.distanceToSqr(camera)<(RANGE+20)*(RANGE+20))
                    boxes.add(new Region(box.inflate(draft?.008:.004),row.getInt("Color"),draft,row.getBoolean("Off")));
            }
            if(draft){
                if(row.contains("A",Tag.TAG_LONG))addCorner(corners,row,"A",0x72E4E2,camera);
                if(row.contains("B",Tag.TAG_LONG))addCorner(corners,row,"B",0xFFD47E,camera);
            }
        }
        if(showRepairs)for(long position:repairs){
            var box=new AABB(BlockPos.of(position)).inflate(.045);
            if(box.distanceToSqr(camera)<96*96)corners.add(new Region(box,0xFF3B26,true,false));
        }
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try{
            var mesh=new Mesh(event.getModelViewMatrix(),camera);
            for(Region region:boxes)drawRegion(mesh,region,false);
            for(Region corner:corners)drawRegion(mesh,corner,false);
            for(var bounds:warnings)groundOutline(mesh,mc.level,bounds);
            mesh.finish();
            if(!corners.isEmpty()||!boxes.isEmpty()){
                RenderSystem.disableDepthTest();
                var through=new Mesh(event.getModelViewMatrix(),camera);
                for(Region region:boxes)if(region.draft)drawRegion(through,region,true);
                for(Region region:corners)drawRegion(through,region,true);
                through.finish();
            }
        }finally{
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static AABB selection(CompoundTag row){
        return ZoneWands.bounds(BlockPos.of(row.getLong("A")),BlockPos.of(row.getLong("B")));
    }
    private static void addCorner(List<Region> corners,CompoundTag row,String key,int color,Vec3 camera){
        var center=Vec3.atCenterOf(BlockPos.of(row.getLong(key)));
        if(center.distanceToSqr(camera)<RANGE*RANGE)corners.add(new Region(AABB.ofSize(center,1.05,1.05,1.05),color,true,false));
    }

    private static void drawRegion(Mesh mesh,Region region,boolean through){
        var box=region.box;
        double[] low={box.minX,box.minY,box.minZ},high={box.maxX,box.maxY,box.maxZ};
        double[] at={mesh.camera.x,mesh.camera.y,mesh.camera.z};
        double alpha=region.off?.35:1;
        if(!through)for(int fixed=0;fixed<3;fixed++){
            face(mesh,region,fixed,low[fixed],low,high,at,alpha);
            face(mesh,region,fixed,high[fixed],low,high,at,alpha);
        }
        if(through||region.draft||!region.off)for(int axis=0;axis<3;axis++){
            int u=(axis+1)%3,v=(axis+2)%3;
            double lo=Math.max(low[axis],at[axis]-RANGE),hi=Math.min(high[axis],at[axis]+RANGE);
            if(hi<=lo)continue;
            for(double f:new double[]{low[u],high[u]})for(double g:new double[]{low[v],high[v]}){
                if(Math.abs(f-at[u])>RANGE||Math.abs(g-at[v])>RANGE)continue;
                Vec3 a=point(axis,lo,f,g),b=point(axis,hi,f,g);
                double width=through?.023:region.draft?.031:.019;
                mesh.line(a,b,width*pixelScale(mesh.camera,a,b),region.color,
                        (through?.23:region.draft?.95:.61)*alpha);
            }
        }
    }

    private static void face(Mesh mesh,Region region,int fixed,double at,double[] low,double[] high,double[] camera,double opacity){
        int u=(fixed+1)%3,v=(fixed+2)%3;
        double a=Math.max(low[u],camera[u]-RANGE),b=Math.min(high[u],camera[u]+RANGE);
        double c=Math.max(low[v],camera[v]-RANGE),d=Math.min(high[v],camera[v]+RANGE);
        if(b<=a||d<=c||Math.abs(at-camera[fixed])>RANGE)return;
        Vec3 first=point(fixed,at,a,c),second=point(fixed,at,b,c);
        mesh.quad(first,second,point(fixed,at,b,d),point(fixed,at,a,d),region.color,(region.draft?.10:.044)*opacity);
        if(!region.draft)return;
        int spacing=Math.max(1,(int)Math.ceil(Math.max(b-a,d-c)/20));
        for(double tile=Math.ceil(a/spacing)*spacing;tile<b;tile+=spacing)
            mesh.line(point(fixed,at,tile,c),point(fixed,at,tile,d),.011,region.color,.28*opacity);
        for(double tile=Math.ceil(c/spacing)*spacing;tile<d;tile+=spacing)
            mesh.line(point(fixed,at,a,tile),point(fixed,at,b,tile),.011,region.color,.28*opacity);
    }

    private static double pixelScale(Vec3 camera,Vec3 a,Vec3 b){
        Vec3 ab=b.subtract(a);
        double t=Math.clamp(camera.subtract(a).dot(ab)/ab.lengthSqr(),0,1);
        return Math.clamp(a.add(ab.scale(t)).distanceTo(camera)/19,1,6);
    }
    private static Vec3 point(int axis,double at,double u,double v){
        return switch(axis){case 0->new Vec3(at,u,v);case 1->new Vec3(v,at,u);default->new Vec3(u,v,at);};
    }

    private static void groundOutline(Mesh mesh,ClientLevel world,AABB box){
        edge(mesh,world,box,false,(int)box.minX,1);
        edge(mesh,world,box,false,(int)box.maxX,-1);
        edge(mesh,world,box,true,(int)box.minZ,1);
        edge(mesh,world,box,true,(int)box.maxZ,-1);
    }

    private static void edge(Mesh mesh,ClientLevel world,AABB box,boolean alongX,int fixed,int inward){
        double viewerAcross=alongX?mesh.camera.z:mesh.camera.x;
        double viewerAlong=alongX?mesh.camera.x:mesh.camera.z;
        if(Math.abs(viewerAcross-fixed)>112)return;
        int from=(int)(alongX?box.minX:box.minZ),to=(int)(alongX?box.maxX:box.maxZ);
        int start=Math.max(from,(int)Math.floor(viewerAlong-112));
        int end=Math.min(to,(int)Math.ceil(viewerAlong+112));
        if((start-from)%2!=0)start++;
        for(int p=start;p<end;p+=2){
            double inside=edgeGround(world,box,mesh.camera.y,alongX,fixed,p,inward);
            double outside=edgeGround(world,box,mesh.camera.y,alongX,fixed,p,-inward);
            if(Double.isFinite(inside)&&Double.isFinite(outside)&&Math.abs(inside-outside)<.002){
                dash(mesh,alongX,p,fixed-.125,fixed+.125,inside);
            }else{
                if(Double.isFinite(inside))dash(mesh,alongX,p,fixed,fixed+inward*.125,inside);
                if(Double.isFinite(outside))dash(mesh,alongX,p,fixed,fixed-inward*.125,outside);
                double height=Math.abs(inside-outside);
                if(height>=.10&&height<=1.05){
                    int lower=inside<outside?inward:-inward;
                    stepStripe(mesh,alongX,p,fixed,lower,Math.min(inside,outside),Math.max(inside,outside));
                }
            }
        }
    }

    private static double edgeGround(ClientLevel world,AABB box,double eye,boolean alongX,int fixed,int along,int side){
        int column=side>0?fixed:fixed-1;
        return ground(world,alongX?along:column,alongX?column:along,eye,box);
    }

    private static void dash(Mesh mesh,boolean alongX,int block,double edgeA,double edgeB,double surface){
        double low=Math.min(edgeA,edgeB),high=Math.max(edgeA,edgeB);
        double width=high-low;
        double y=surface+.019;
        bevel(mesh,alongX,block+.074,block+.926,low,high,y,DASH_SHADOW,.96);
        bevel(mesh,alongX,block+.113,block+.887,low+.014,high-.014,y+.003,DASH_RED,1);
        stripe(mesh,alongX,block+.228,block+.772,low+width*.28,high-width*.28,y+.005,DASH_HIGHLIGHT,.76);
    }

    private static void bevel(Mesh mesh,boolean alongX,double from,double to,double low,double high,double y,int color,double alpha){
        double cut=Math.min(.09,(high-low)*.47);
        double shoulder=(high-low)*.29;
        stripe(mesh,alongX,from+cut,to-cut,low,high,y,color,alpha);
        mesh.quad(onStripe(alongX,from,low+shoulder,y),onStripe(alongX,from+cut,low,y),
                onStripe(alongX,from+cut,high,y),onStripe(alongX,from,high-shoulder,y),color,alpha);
        mesh.quad(onStripe(alongX,to-cut,low,y),onStripe(alongX,to,low+shoulder,y),
                onStripe(alongX,to,high-shoulder,y),onStripe(alongX,to-cut,high,y),color,alpha);
    }

    private static void stepStripe(Mesh mesh,boolean alongX,int block,double boundary,int lower,double bottom,double top){
        double edge=boundary+lower*.012;
        mesh.quad(onStripe(alongX,block+.16,edge,bottom+.025),onStripe(alongX,block+.84,edge,bottom+.025),
                onStripe(alongX,block+.84,edge,top+.018),onStripe(alongX,block+.16,edge,top+.018),DASH_SHADOW,.91);
        double face=boundary+lower*.016;
        mesh.quad(onStripe(alongX,block+.225,face,bottom+.043),onStripe(alongX,block+.775,face,bottom+.043),
                onStripe(alongX,block+.775,face,top+.013),onStripe(alongX,block+.225,face,top+.013),DASH_RED,.94);
    }

    private static Vec3 onStripe(boolean alongX,double along,double across,double y){
        return alongX?new Vec3(along,y,across):new Vec3(across,y,along);
    }

    static double ground(ClientLevel world,int x,int z,double eye,AABB bounds){
        if(!world.hasChunk(x>>4,z>>4))return Double.NaN;
        int surface=world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        var column=new BlockPos(x,world.getMinBuildHeight(),z);
        if(eye>=surface-5){
            double y=surfaceNear(world,column,surface,surface-8);
            if(Double.isFinite(y)&&y>=bounds.minY-8&&y<=bounds.maxY+8)return y;
        }
        int start=(int)Math.floor(Math.min(eye+1,bounds.maxY+5));
        int stop=(int)Math.floor(Math.max(eye-16,bounds.minY-8));
        return surfaceNear(world,column,start,stop);
    }

    private static double surfaceNear(ClientLevel world,BlockPos column,int start,int stop){
        int high=Math.min(start,world.getMaxBuildHeight()-1),low=Math.max(stop,world.getMinBuildHeight());
        for(int y=high;y>=low;y--){
            BlockPos floor=column.atY(y);
            var shape=world.getBlockState(floor).getCollisionShape(world,floor,CollisionContext.empty());
            if(shape.isEmpty()||!world.getBlockState(floor.above()).getCollisionShape(world,floor.above()).isEmpty())continue;
            if(world.getBlockState(floor).is(net.minecraft.tags.BlockTags.LEAVES))continue;
            return y+shape.max(Direction.Axis.Y);
        }
        return Double.NaN;
    }

    private static void stripe(Mesh mesh,boolean alongX,double from,double to,double near,double far,double y,int color,double alpha){
        if(alongX)mesh.quad(new Vec3(from,y,near),new Vec3(to,y,near),new Vec3(to,y,far),new Vec3(from,y,far),color,alpha);
        else mesh.quad(new Vec3(near,y,from),new Vec3(near,y,to),new Vec3(far,y,to),new Vec3(far,y,from),color,alpha);
    }

    private static final class Mesh {
        final Matrix4f view;
        final Vec3 camera;
        BufferBuilder buffer;
        Mesh(Matrix4f view,Vec3 camera){this.view=view;this.camera=camera;}
        void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int color,double alpha){
            if(buffer==null)buffer=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
            int argb=(int)(alpha*255)<<24|color;
            vertex(a,argb);vertex(b,argb);vertex(c,argb);vertex(d,argb);
        }
        void vertex(Vec3 p,int argb){
            buffer.addVertex(view,(float)(p.x-camera.x),(float)(p.y-camera.y),(float)(p.z-camera.z)).setColor(argb);
        }
        void line(Vec3 a,Vec3 b,double w,int color,double alpha){
            Vec3 side=b.subtract(a).cross(a.lerp(b,.5).subtract(camera)).normalize().scale(w);
            if(side.lengthSqr()==0)return;
            quad(a.subtract(side),a.add(side),b.add(side),b.subtract(side),color,alpha);
        }
        void finish(){if(buffer!=null){var built=buffer.build();if(built!=null)BufferUploader.drawWithShader(built);}}
    }
    private ZoneWandClient(){}
}
