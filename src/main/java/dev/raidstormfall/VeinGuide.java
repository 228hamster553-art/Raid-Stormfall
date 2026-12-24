package dev.raidstormfall;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

final class VeinGuide {
    private static final String TRACK="TrackedOreVein";

    static void select(ServerPlayer player,BlockPos target){
        var profile=PdaProfile.get(player);
        profile.player(player).putLong(TRACK,target.asLong());
        profile.setDirty();
        send(player);
    }

    static void clear(ServerPlayer player){
        var profile=PdaProfile.get(player);
        profile.player(player).remove(TRACK);
        profile.setDirty();
        send(player);
    }

    static void tick(MinecraftServer server){
        if(server.overworld().getGameTime()%8!=0)return;
        for(var player:server.getPlayerList().getPlayers())send(player);
    }

    private static void send(ServerPlayer player){
        var report=new CompoundTag();
        var profile=PdaProfile.get(player).player(player);
        if(player.level().dimension().equals(Bunkers.KEY)&&profile.contains(TRACK,net.minecraft.nbt.Tag.TAG_LONG)){
            BlockPos target=BlockPos.of(profile.getLong(TRACK));
            double dx=target.getX()+.5-player.getX(),dz=target.getZ()+.5-player.getZ();
            double horizontal=Math.hypot(dx,dz);
            int skyDirection=Math.floorMod((int)Math.round(Math.toDegrees(Math.atan2(dx,-dz))/45),8);
            int angle=(int)(Math.round(Mth.wrapDegrees(Math.toDegrees(Math.atan2(-dx,dz))-player.getYRot())/5)*5);
            int step=horizontal>500?50:horizontal>120?25:horizontal>30?10:5;
            int altitude=target.getY()-player.blockPosition().getY();
            int verticalStep=Math.abs(altitude)>32?8:4;
            int vertical=(int)Math.round(altitude/(double)verticalStep)*verticalStep;
            report.putBoolean("Active",true);
            report.putInt("Turn",angle);
            report.putInt("Direction",skyDirection);
            report.putInt("Distance",(int)Math.round(horizontal/step)*step);
            report.putInt("Vertical",vertical);
            report.putBoolean("AtVein",horizontal<=24&&Math.abs(altitude)<=20);
        }
        PacketDistributor.sendToPlayer(player,new Reading(report));
    }

    record Reading(CompoundTag data) implements CustomPacketPayload{
        static final Type<Reading> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"vein_guide"));
        static final StreamCodec<io.netty.buffer.ByteBuf,Reading> CODEC=ByteBufCodecs.COMPOUND_TAG.map(Reading::new,Reading::data);
        @Override public Type<Reading> type(){return TYPE;}
    }
    private VeinGuide(){}
}
