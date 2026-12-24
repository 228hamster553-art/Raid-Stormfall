package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

record MissileZoneBorders(String dimension, List<AABB> boxes) implements CustomPacketPayload {
    static final Type<MissileZoneBorders> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "missile_zone_borders"));
    static final StreamCodec<FriendlyByteBuf, MissileZoneBorders> CODEC = StreamCodec.of((buf, packet) -> {
        buf.writeUtf(packet.dimension(), 256);
        buf.writeVarInt(packet.boxes().size());
        for (var box : packet.boxes()) {
            buf.writeInt((int) box.minX);
            buf.writeInt((int) box.minY);
            buf.writeInt((int) box.minZ);
            buf.writeInt((int) box.maxX);
            buf.writeInt((int) box.maxY);
            buf.writeInt((int) box.maxZ);
        }
    }, buf -> {
        String dimension = buf.readUtf(256);
        int size = buf.readVarInt();
        if (size < 0 || size > RaidOperations.LIMIT) throw new IllegalArgumentException("Invalid missile zone count");
        var boxes = new ArrayList<AABB>(size);
        for (int i = 0; i < size; i++)
            boxes.add(new AABB(buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt()));
        return new MissileZoneBorders(dimension, List.copyOf(boxes));
    });

    static boolean nearBorder(AABB box, double x, double z) {
        double range = 148;
        boolean xEdge = Math.min(Math.abs(x - box.minX), Math.abs(x - box.maxX)) <= range
                && z >= box.minZ - range && z <= box.maxZ + range;
        boolean zEdge = Math.min(Math.abs(z - box.minZ), Math.abs(z - box.maxZ)) <= range
                && x >= box.minX - range && x <= box.maxX + range;
        return xEdge || zEdge;
    }

    @Override public Type<MissileZoneBorders> type() { return TYPE; }
}
