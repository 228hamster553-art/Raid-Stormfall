package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;

final class FieldEffects {
    private static ClientLevel level;
    private static final Set<Integer> team = new HashSet<>();
    private static int target = -1;
    private static final List<Vec3> marks = new ArrayList<>();

    private static void current() {
        ClientLevel next = Minecraft.getInstance().level;
        if (next != level) {
            level = next;
            team.clear();
            marks.clear();
            target = -1;
        }
    }

    static void receive(CompoundTag packet) {
        current();
        team.clear();
        for (int id : packet.getIntArray("Teammates")) team.add(id);
        target = packet.contains("Target") ? packet.getInt("Target") : -1;
        marks.clear();
        for (Tag entry : packet.getList("Traces", Tag.TAG_COMPOUND)) {
            var point = (CompoundTag) entry;
            marks.add(new Vec3(point.getDouble("X"), point.getDouble("Y"), point.getDouble("Z")));
        }
    }

    static List<Vec3> traces() {
        current();
        return marks;
    }

    static void outline(AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model, PoseStack pose, int light) {
        current();
        int id = player.getId();
        if (id != target && !team.contains(id)) return;
        Minecraft client = Minecraft.getInstance();
        if (!client.levelRenderer.shouldShowEntityOutlines()) return;
        var outlines = client.renderBuffers().outlineBufferSource();
        if (id == target) outlines.setColor(255, 66, 65, 255);
        else outlines.setColor(255, 151, 54, 255);
        model.renderToBuffer(pose, outlines.getBuffer(RenderType.outline(player.getSkin().texture())), light,
                OverlayTexture.NO_OVERLAY, -1);
        client.levelRenderer.requestOutlineEffect();
    }
}
