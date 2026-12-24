package dev.raidstormfall;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.extensions.common.IClientMobEffectExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class RaidSignalsClient {
    private static final int BLUE = 0x54BFFF;
    private static final int ICE = 0xCBF7FF;
    private static final int AMBER = 0xFFAD26;
    private static final int WHITE_GOLD = 0xFFF9B2;
    private static final int CONTACT_TIME = 36;
    private static final int FLASH_TICKS = 22;
    private static final int TRAIL_TICKS = 104;
    private static final int TRAIL_SAMPLES = 54;
    private static final ResourceLocation VEIL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "textures/effect/scan_veil.png");
    private static final ResourceLocation SMOKE_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "textures/effect/rocket_smoke.png");
    private static final SoundEvent LAUNCH_SOUND = SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "signal_rocket.launch"));
    private static final SoundEvent FLIGHT_SOUND = SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "signal_rocket.flight"));
    private static final SoundEvent FLYBY_SOUND = SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "signal_rocket.flyby"));
    private static final boolean DISTANT_HORIZONS = net.neoforged.fml.ModList.get().isLoaded("distanthorizons");
    private static final Map<Integer, ScannerHum> HUMS = new HashMap<>();
    private static final Map<Integer, Scan> SCANS = new HashMap<>();
    private static final Map<Integer, Ping> CONTACTS = new HashMap<>();
    private static final Map<Integer, Trail> TRAILS = new HashMap<>();
    private static final Map<Integer, Long> TINTS = new HashMap<>();
    private static final Map<Integer, Long> MARKS = new HashMap<>();
    private static final List<SkyFlash> FLASHES = new ArrayList<>();
    private static final List<SkyFlash> LAUNCH_STARS = new ArrayList<>();
    private static final int LAUNCH_STAR_TICKS = 46;
    private static ClientLevel dimension;
    private static ShaderInstance translucentShader;

    @EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Shaders {
        @SubscribeEvent
        public static void hideIlluminationMarker(RegisterClientExtensionsEvent event) {
            event.registerMobEffect(new IClientMobEffectExtensions() {
                @Override public boolean isVisibleInInventory(net.minecraft.world.effect.MobEffectInstance effect) { return false; }
                @Override public boolean isVisibleInGui(net.minecraft.world.effect.MobEffectInstance effect) { return false; }
            }, MissileIllumination.TINT);
        }

        @SubscribeEvent
        public static void addLayers(EntityRenderersEvent.AddLayers event) {
            for (var skin : event.getSkins()) {
                if (event.getSkin(skin) instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new ScanLightLayer(renderer));
                    renderer.addLayer(new PlayerCensorLayer(renderer));
                }
            }
        }

        @SubscribeEvent
        public static void register(RegisterShadersEvent event) throws IOException {
            ShaderInstance instance = new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "signal_translucent"),
                    DefaultVertexFormat.POSITION_TEX_COLOR);
            event.registerShader(instance, shader -> translucentShader = shader);
        }
    }

    private static final class ScanLightLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        ScanLightLayer(PlayerRenderer parent) {
            super(parent);
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                           float limbSwing, float limbAmount, float partialTick, float age, float yaw, float pitch) {
            if (!player.isAlive()) return;
            FieldCableClient.captureSocket(player,pose,getParentModel().body);
            FieldEffects.outline(player, getParentModel(), pose, light);
            if (player.isInvisible() || !marked(player.getId())) return;
            var buffer = buffers.getBuffer(RenderType.entityTranslucentEmissive(player.getSkin().texture(), false));
            getParentModel().renderToBuffer(pose, buffer, light, OverlayTexture.NO_OVERLAY, 0x8034A7FF);
        }
    }

    @SubscribeEvent
    public static void colorIlluminatedPlayer(RenderLivingEvent.Pre<?, ?> event) {
        if (event.getEntity() instanceof AbstractClientPlayer player && illuminated(player)
                && event.getMultiBufferSource() instanceof OutlineBufferSource outlines) {
            int color = MissileIllumination.COLOR;
            outlines.setColor(color >> 16, color >> 8 & 255, color & 255, 255);
        }
    }

    private record SkyFlash(Vec3 position, long started) {}

    private record Scan(RaidSignals.Effect effect, long started) {}
    private record Ping(Vec3 location, long time) {}

    private record Sample(Vec3 point, long tick) {}
    private record Puff(Vec3 point, double radius, double angle, int shape, int color, float alpha, double depth) {}

    private static final class Trail {
        final ArrayDeque<Sample> samples = new ArrayDeque<>();
        long updated;
        boolean ended;
        RocketAudio sound;
    }

    private static final class RocketAudio extends AbstractTickableSoundInstance {
        private final Trail trail;
        private long previousSample = Long.MIN_VALUE;
        private double previousDistance;
        private double closingSpeed;
        private boolean flyby;

        RocketAudio(Trail trail) {
            super(FLIGHT_SOUND, SoundSource.PLAYERS, RandomSource.create());
            this.trail = trail;
            looping = true;
            Vec3 position = trail.samples.getLast().point();
            x = position.x;
            y = position.y;
            z = position.z;
            volume = 0.095F;
            pitch = 0.97F;
        }

        @Override public void tick() {
            Minecraft client = Minecraft.getInstance();
            ClientLevel current = client.level;
            if (current == null || current != dimension || trail.ended || current.getGameTime() - trail.updated > 12) {
                stop();
                return;
            }

            Sample latest = trail.samples.getLast();
            Vec3 point = latest.point();
            x += (point.x - x) * 0.72;
            y += (point.y - y) * 0.72;
            z += (point.z - z) * 0.72;
            if (client.player == null) return;

            double distance = client.player.getEyePosition().distanceTo(point);
            if (distance > 156) {
                stop();
                return;
            }
            if (latest.tick() != previousSample) {
                // Flight positions arrive every two ticks. Calculate the Doppler change over the sample interval.
                long interval = previousSample == Long.MIN_VALUE ? 0 : latest.tick() - previousSample;
                closingSpeed = interval > 0 ? Math.clamp((previousDistance - distance) / interval, -3.1, 3.1) : 0;
                previousSample = latest.tick();
                previousDistance = distance;
            }
            float targetPitch = (float) (0.97 + closingSpeed * 0.038);
            pitch += (targetPitch - pitch) * 0.38F;
            float targetVolume = (float) (0.07 + 0.87 * Math.exp(-distance / 24));
            volume += (targetVolume - volume) * 0.56F;
            if (!flyby && distance < 19 && closingSpeed > 0.16) {
                flyby = true;
                client.getSoundManager().play(new SimpleSoundInstance(FLYBY_SOUND,
                        SoundSource.PLAYERS, 0.88F, 1.0F, RandomSource.create(), x, y, z));
            }
        }
    }

    private static Vec3 scannerPoint(Scan scan, long tick, Vec3 listener) {
        var effect = scan.effect;
        Vec3 center = effect.center(tick - scan.started);
        Vec3 across = effect.cross();
        double half = effect.width() / 2.0;
        Vec3 horizontal = center.add(across.scale(Math.clamp(across.dot(listener.subtract(center)), -half, half)));
        return atY(horizontal, Math.clamp(listener.y, center.y, center.y + effect.height()));
    }

    private static final class ScannerHum extends AbstractTickableSoundInstance {
        private final int id;
        private final ClientLevel world;

        ScannerHum(int id, ClientLevel world, Vec3 point) {
            super(net.minecraft.sounds.SoundEvents.BEACON_AMBIENT, SoundSource.BLOCKS, RandomSource.create());
            this.id = id;
            this.world = world;
            x = point.x;
            y = point.y;
            z = point.z;
            volume = .035F;
            pitch = .68F;
            attenuation = net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE;
            looping = true;
        }

        @Override public void tick() {
            Minecraft mc = Minecraft.getInstance();
            Scan scan = SCANS.get(id);
            if (mc.level != world || mc.player == null || scan == null
                    || world.getGameTime() - scan.started >= scan.effect.duration()) {
                stop();
                return;
            }
            Vec3 listener = mc.gameRenderer.getMainCamera().getPosition();
            Vec3 point = scannerPoint(scan, world.getGameTime(), listener);
            double distance = point.distanceTo(listener);
            if (distance > 64) {
                stop();
                return;
            }
            x = point.x;
            y = point.y;
            z = point.z;
            volume += ((float) (.025 + .66 * Math.pow(1 - distance / 64, 1.3)) - volume) * .32F;
        }
    }

    @SubscribeEvent
    public static void tickScannerSound(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        ClientLevel world = updateLevel();
        var mc = Minecraft.getInstance();
        if (world == null || mc.player == null) return;
        HUMS.values().removeIf(ScannerHum::isStopped);
        Vec3 listener = mc.gameRenderer.getMainCamera().getPosition();
        SCANS.forEach((id, scan) -> {
            if (HUMS.containsKey(id) || world.getGameTime() - scan.started >= scan.effect.duration()) return;
            Vec3 point = scannerPoint(scan, world.getGameTime(), listener);
            if (point.distanceToSqr(listener) > 64 * 64) return;
            var hum = new ScannerHum(id, world, point);
            HUMS.put(id, hum);
            mc.getSoundManager().play(hum);
        });
    }

    static void receive(MissileZoneBorders packet) {
        ZoneWandClient.warnings(packet);
    }

    private RaidSignalsClient() {}

    private static ClientLevel updateLevel() {
        ClientLevel current = Minecraft.getInstance().level;
        if (dimension != current) {
            SCANS.clear();
            HUMS.clear();
            CONTACTS.clear();
            MARKS.clear();
            TINTS.clear();
            FLASHES.clear();
            LAUNCH_STARS.clear();
            for (Trail trail : TRAILS.values()) trail.ended = true;
            TRAILS.clear();
            dimension = current;
        }
        return current;
    }

    static void receive(RaidSignals.Effect packet) {
        ClientLevel level = updateLevel();
        if (level == null) return;
        if (packet.age() < 0) SCANS.remove(packet.id());
        else SCANS.putIfAbsent(packet.id(), new Scan(packet, level.getGameTime() - packet.age()));
    }

    static void receive(RaidSignals.Contact packet) {
        ClientLevel level = updateLevel();
        if (level != null) CONTACTS.put(packet.id(), new Ping(packet.position(), level.getGameTime()));
    }

    static void receive(RaidSignals.Mark packet) {
        ClientLevel level = updateLevel();
        if (level == null) return;
        if (packet.expiresAt() <= level.getGameTime()) MARKS.remove(packet.entityId());
        else MARKS.put(packet.entityId(), packet.expiresAt());
    }

    private static boolean illuminated(AbstractClientPlayer player) {
        ClientLevel level = updateLevel();
        return level != null && (player.hasEffect(MissileIllumination.TINT)
                || TINTS.getOrDefault(player.getId(), 0L) > level.getGameTime());
    }

    static void receive(RaidSignals.Tint packet) {
        ClientLevel level = updateLevel();
        if (level != null && packet.expiresAt() > level.getGameTime()) TINTS.put(packet.entityId(), packet.expiresAt());
        else TINTS.remove(packet.entityId());
    }

    static void receive(RaidSignals.Flash packet) {
        ClientLevel level = updateLevel();
        if(level==null)return;
        FLASHES.add(new SkyFlash(packet.position(),level.getGameTime()));
        var player=Minecraft.getInstance().player;
        if(player==null)return;
        var offset=packet.position().subtract(player.getEyePosition());
        if(offset.lengthSqr()>768d*768||offset.lengthSqr()<.01)return;
        var direction=offset.normalize();
        if(player.getLookAngle().dot(direction)>.82){
            Vec3 from=player.getEyePosition(),to=from.add(direction.scale(Math.min(64,offset.length())));
            if(level.clip(new net.minecraft.world.level.ClipContext(from,to,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,player))
                    .getType()==net.minecraft.world.phys.HitResult.Type.MISS)MedicalClient.flash();
        }
    }

    private static boolean marked(int entityId) {
        return dimension != null && Minecraft.getInstance().level == dimension
                && MARKS.getOrDefault(entityId, 0L) > dimension.getGameTime();
    }

    @SubscribeEvent
    public static void renderMark(RenderGuiEvent.Post event) {
        var player = Minecraft.getInstance().player;
        if (player == null || !player.isAlive() || !marked(player.getId())) return;
        var gui = event.getGuiGraphics();
        float pulse = 0.8F + 0.2F * (float) Math.sin(player.tickCount * 0.23F);
        int color = (int) (75 * pulse) << 24 | BLUE;
        int width = gui.guiWidth();
        int height = gui.guiHeight();
        int edge = Math.max(12, height / 7);
        gui.fillGradient(0, 0, width, edge, color, BLUE);
        gui.fillGradient(0, height - edge, width, height, BLUE, color);
    }

    static void receive(RaidSignals.RocketFrame packet) {
        ClientLevel level = updateLevel();
        if (level == null) return;
        Trail trail = TRAILS.computeIfAbsent(packet.id(), ignored -> new Trail());
        trail.updated = level.getGameTime();
        trail.ended = packet.ended();
        if (trail.samples.isEmpty() || !trail.samples.getLast().point().equals(packet.position())) {
            if (trail.samples.size() >= TRAIL_SAMPLES) trail.samples.removeFirst();
            trail.samples.addLast(new Sample(packet.position(), trail.updated));
        }
        Minecraft client = Minecraft.getInstance();
        if (packet.launch()) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(LAUNCH_SOUND, 1, 0.64F));
            LAUNCH_STARS.add(new SkyFlash(packet.position(), level.getGameTime()));
        }
        if ((trail.sound == null || trail.sound.isStopped()) && !trail.ended && client.player != null
                && client.player.getEyePosition().distanceToSqr(packet.position()) <= 140 * 140) {
            trail.sound = new RocketAudio(trail);
            client.getSoundManager().play(trail.sound);
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            renderSky(event);
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        ClientLevel level = updateLevel();
        if (level == null) return;
        long tick = level.getGameTime();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        SCANS.values().removeIf(scan -> tick - scan.started >= scan.effect.duration());
        TRAILS.values().removeIf(trail -> tick - trail.updated >= TRAIL_TICKS);
        CONTACTS.values().removeIf(contact -> tick - contact.time >= CONTACT_TIME);
        MARKS.values().removeIf(expiresAt -> expiresAt <= tick);
        TINTS.values().removeIf(expiresAt -> expiresAt <= tick);
        FLASHES.removeIf(flash -> tick - flash.started >= FLASH_TICKS);
        var marks = FieldEffects.traces();
        if (SCANS.isEmpty() && TRAILS.isEmpty() && CONTACTS.isEmpty() && FLASHES.isEmpty() && marks.isEmpty()) return;

        Vec3 camera = event.getCamera().getPosition();
        Matrix4f view = event.getModelViewMatrix();
        Matrix4f terrainProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        // Keep the original FOV and near plane, but let actual world vertices extend beyond the terrain far plane.
        float near = terrainProjection.m32() / (terrainProjection.m22() - 1);
        var skyProjection = new Matrix4f(terrainProjection).m22(-1).m32(-2 * near);
        // Preserve the projection supplied by DH for its terrain/depth composite.
        double far = DISTANT_HORIZONS ? forwardCap(terrainProjection) : Double.POSITIVE_INFINITY;
        if (!DISTANT_HORIZONS) RenderSystem.setProjectionMatrix(skyProjection, sorting);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        try {
            RenderSystem.setShader(() -> translucentShader != null ? translucentShader : GameRenderer.getPositionTexColorShader());
            if (!SCANS.isEmpty()) {
                RenderSystem.setShaderTexture(0, VEIL_TEXTURE);
                var curtain = new TextureMesh(view, camera, far);
                for (Scan scan : SCANS.values()) {
                    float age = tick - scan.started + partial;
                    drawVeil(curtain, scan.effect, age);
                }
                curtain.finish();
            }
            if (!TRAILS.isEmpty()) {
                RenderSystem.setShaderTexture(0, SMOKE_TEXTURE);
                var smoke = new TextureMesh(view, camera, far);
                List<Puff> puffs = new ArrayList<>();
                TRAILS.forEach((id, trail) -> collectSmoke(puffs, trail, id, camera, tick + (double) partial));
                puffs.sort(Comparator.comparingDouble(Puff::depth).reversed());
                Vec3 horizontal = new Vec3(event.getCamera().getLeftVector()).scale(-1);
                Vec3 vertical = new Vec3(event.getCamera().getUpVector());
                for (Puff puff : puffs) smoke.billboard(puff, horizontal, vertical);
                smoke.finish();
            }

            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            var mesh = new Mesh(view, camera, far);
            for (Scan scan : SCANS.values()) {
                float age = tick - scan.started + partial;
                drawScan(mesh, scan.effect, age, level);
            }
            for (Trail trail : TRAILS.values()) {
                drawRocket(mesh, trail, tick + (double) partial);
            }
            for (Vec3 point : marks) {
                Vec3 a = point.add(-.15, 0, -.10), b = point.add(.15, 0, -.10);
                mesh.quad(a, b, point.add(.13, 0, .13), point.add(-.13, 0, .13), 0xFF6457, .74F, .74F, .68F, .68F);
            }
            if(!RaidWorldEventClient.hideStormSky()) {
                for (SkyFlash flash : FLASHES) drawSkyFlash(mesh, flash, tick - flash.started + partial);
            }
            mesh.finish();

            if (!CONTACTS.isEmpty()) {
                RenderSystem.disableDepthTest();
                var contacts = new Mesh(view, camera);
                CONTACTS.forEach((id, ping) -> {
                    var entity = level.getEntity(id);
                    Vec3 anchor = entity == null ? ping.location : entity.getPosition(partial).add(0, entity.getBbHeight() * 0.55, 0);
                    drawContact(contacts, anchor, tick - ping.time + partial);
                });
                contacts.finish();
            }
        } finally {
            if (!DISTANT_HORIZONS) RenderSystem.setProjectionMatrix(terrainProjection, sorting);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }


    private static void renderSky(RenderLevelStageEvent event) {
        ClientLevel level = updateLevel();
        if (RaidWorldEventClient.hideStormSky()) return;
        if (level == null || !level.dimensionType().hasSkyLight() || level.dimensionType().hasCeiling()) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        long now = level.getGameTime();
        LAUNCH_STARS.removeIf(flash -> now - flash.started >= LAUNCH_STAR_TICKS);
        boolean overworld = level.dimension().equals(net.minecraft.world.level.Level.OVERWORLD);
        float night = overworld ? Math.clamp(level.getStarBrightness(partial) * 2.4F, 0, 1)
                * (1 - level.getRainLevel(partial)) : 0;
        if (night < .01F && SCANS.isEmpty() && LAUNCH_STARS.isEmpty()) return;
        Vec3 camera = event.getCamera().getPosition();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // With depth testing off the sky cannot write depth. Leave the terrain write mask intact.
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        try {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            // Draw unit bearings at fixed radius, using only the camera's rotation.
            var sky = new Mesh(event.getModelViewMatrix(), Vec3.ZERO);
            if (night >= .01F) {
                Vec3 look = new Vec3(event.getCamera().getLookVector());
                for (var formation : SatellitesScreen.formations()) {
                    if (formation.enabled()) drawFormation(sky, formation, now + (double) partial, night, look);
                }
            }
            for (Scan scan : SCANS.values()) {
                float age = now - scan.started + partial;
                if (age < 0 || age >= scan.effect.duration()) continue;
                Vec3 roof = scan.effect.center(age).add(0, scan.effect.height(), 0);
                Vec3 halfWidth = scan.effect.cross().scale(scan.effect.width() * .5);
                Vec3 direction = skyBearing(roof, camera);
                double highestEdge = Math.max(skyBearing(roof.subtract(halfWidth), camera).y,
                        skyBearing(roof.add(halfWidth), camera).y);
                direction = atElevation(direction, Math.asin(Math.max(direction.y, highestEdge)) + Math.toRadians(3.2));
                float fade = Math.clamp(Math.min(age / 7, (scan.effect.duration() - age) / 10), 0, 1);
                float pulse = .8F + .2F * (float) Math.sin(age * .12);
                drawSatellite(sky, direction, 2.45, 0x54BFFF, fade * pulse);
            }
            for (SkyFlash star : LAUNCH_STARS) {
                float age = now - star.started + partial;
                float pulse = (float) Math.exp(-age * .065F) * (.18F + .82F *
                        (float) Math.pow(Math.cos(age * .31F), 4));
                Vec3 direction = skyBearing(star.position, camera);
                Vec3 glint = atElevation(direction, Math.asin(direction.y) + Math.toRadians(5.5));
                drawSatellite(sky, glint, 5 + age * .023, 0x72C8FF, pulse);
            }
            sky.finish();
        } finally {
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }


    private static double forwardCap(Matrix4f projection) {
        double a = projection.m32() / (projection.m22() + 1);
        double b = projection.m32() / (projection.m22() - 1);
        double far = Math.max(a, b);
        return far > 1 && Double.isFinite(far) ? far * .98 : Double.POSITIVE_INFINITY;
    }

    private static Vec3 renderedOffset(Matrix4f view, Vec3 offset, double far) {
        if (!Double.isFinite(far)) return offset;
        double depth = -(view.m02() * offset.x + view.m12() * offset.y + view.m22() * offset.z);
        return depth > far ? offset.scale(far / depth) : offset;
    }

    private static Vec3 skyBearing(Vec3 worldPoint, Vec3 observer) {
        Vec3 relative = worldPoint.subtract(observer);
        return new Vec3(relative.x, Math.max(relative.y, Math.max(1, relative.horizontalDistance() * .24)),
                relative.z).normalize();
    }

    private static Vec3 atElevation(Vec3 bearing, double elevation) {
        double heading = Math.atan2(bearing.x, bearing.z);
        double angle = Math.min(elevation, Math.toRadians(89.5));
        double flat = Math.cos(angle);
        return new Vec3(flat * Math.sin(heading), Math.sin(angle), flat * Math.cos(heading));
    }

    private static void drawFormation(Mesh sky, Satellites.Formation formation, double time, float night, Vec3 look) {
        String stars = formation.stars();
        int first = stars.indexOf('1');
        if (first < 0) return;
        if (formation.size() >= 4096) {
            fillNightSky(sky, formation.color(), night * .78F);
            return;
        }
        double heading = Math.toRadians((formation.azimuth() + formation.speed() * (time - formation.epoch()) / 20) % 360);
        double elevation = Math.toRadians(formation.elevation());
        double spacing = Math.toRadians(formation.spacing());
        double orbitalElevation = elevation + Math.toRadians(7.5) * Math.sin(heading)
                + Math.toRadians(2.6) * Math.sin(2 * heading + .4);
        double bank = .15 * Math.cos(heading) + .05 * Math.cos(2 * heading + .4);
        double size = formation.size() * .82;
        for (int i = first; i >= 0; i = stars.indexOf('1', i + 1)) {
            int gridX = i % Satellites.COLUMNS, gridY = i / Satellites.COLUMNS;
            double angle, latitude;
            if (formation.dome()) {
                angle = heading + (gridX + .5 - Satellites.COLUMNS / 2.0) * (2 * Math.PI / Satellites.COLUMNS);
                latitude = (Satellites.ROWS - gridY - .5) * (Math.PI / 2 / Satellites.ROWS);
            } else {
                double across = Math.clamp((gridX - Satellites.COLUMNS / 2) * spacing, -1.48, 1.48);
                double above = Math.clamp((Satellites.ROWS / 2 - gridY) * spacing, -1.2, 1.2);
                angle = heading + (across * Math.cos(bank) - above * Math.sin(bank))
                        / Math.max(.40, Math.cos(orbitalElevation));
                latitude = Math.clamp(orbitalElevation + across * Math.sin(bank) + above * Math.cos(bank)
                        - .16 * across * across, -1.55, 1.55);
            }
            if (latitude <= 0) continue;
            Vec3 direction = skyPoint(angle, latitude);
            if (size <= 6 && direction.dot(look) < .16) continue;
            float pulse = .89F + .11F * (float) Math.sin(time * .084 + i * .72);
            float alpha = .60F * night * pulse * (float) Math.clamp(direction.y * 8, 0, 1);
            if (formation.dome()) {
                sky.softSpark(direction.scale(24), .035 * size, formation.color(), alpha);
            } else drawSatellite(sky, direction, size, formation.color(), alpha);
        }
    }

    private static Vec3 skyPoint(double heading, double elevation) {
        double flat = Math.cos(elevation);
        return new Vec3(Math.sin(heading) * flat, Math.sin(elevation), Math.cos(heading) * flat);
    }

    private static void fillNightSky(Mesh sky, int color, float alpha) {
        for (int band = 0; band < 8; band++) {
            double lower = band * Math.PI / 16, upper = (band + 1) * Math.PI / 16;
            float lowAlpha = (float) Math.clamp(lower * 6, 0, 1) * alpha;
            float highAlpha = (float) Math.clamp(upper * 6, 0, 1) * alpha;
            for (int side = 0; side < 32; side++) {
                double left = side * Math.PI / 16, right = (side + 1) * Math.PI / 16;
                sky.quad(skyPoint(left, lower).scale(23), skyPoint(right, lower).scale(23),
                        skyPoint(right, upper).scale(23), skyPoint(left, upper).scale(23), color,
                        lowAlpha, lowAlpha, highAlpha, highAlpha);
            }
        }
    }

    private static void drawSatellite(Mesh sky, Vec3 direction, double size, int color, float alpha) {
        Vec3 point = direction.scale(24);
        sky.halo(point, .115 * size, color, .56F * alpha);
        sky.spark(point, .036 * size, color, alpha);
        sky.spark(point, .016 * size, blend(color, 0xFFFFFF, .68), alpha);
    }

    private static void drawSkyFlash(Mesh mesh, SkyFlash flash, float age) {
        Vec3 offset = flash.position.subtract(mesh.camera);
        double horizontal = offset.horizontalDistance();
        // Keep the true bearing and put the flash above the blast, even beyond the render distance.
        double elevation = Math.max(offset.y + 24, Math.max(2, horizontal * 0.18));
        Vec3 sky = new Vec3(offset.x, elevation, offset.z);
        Vec3 point = mesh.camera.add(sky.normalize().scale(Math.min(28, sky.length())));
        float intensity = (float) Math.exp(-age * 0.18);
        double growth = Math.min(28, sky.length()) / 52 * (1 + age * 0.04);
        mesh.halo(point, 5.3 * growth, AMBER, intensity * 0.72F);
        mesh.halo(point, 2.45 * growth, 0xFFD43F, intensity);
        mesh.halo(point, 0.95 * growth, WHITE_GOLD, Math.min(1, intensity * 1.65F));
    }

    private record WallFrame(Vec3 left, Vec3 right, double top, float fade) {}

    private static WallFrame frame(RaidSignals.Effect effect, float age) {
        float fade = Math.clamp(Math.min(age / 7, (effect.duration() - age) / 10), 0, 1);
        Vec3 center = effect.center(age);
        Vec3 radius = effect.cross().scale(effect.width() / 2.0);
        return new WallFrame(center.subtract(radius), center.add(radius), center.y + effect.height(), fade);
    }

    private static void drawVeil(TextureMesh mesh, RaidSignals.Effect effect, float age) {
        WallFrame wall = frame(effect, age);
        float seed = (effect.id() & 31) / 32F;
        float width = effect.width() / 305F;
        float height = (float) ((wall.top - wall.left.y) / 194);
        float pulse = 0.83F + 0.17F * (float) Math.sin(age * 0.096 + seed * 3);
        float u = seed + age * 0.0028F;
        float v = -age * 0.011F;
        int tint = blend(0x4267BA, 0x85CDFF, 0.43 + 0.37 * Math.sin(age * 0.048 + seed));
        mesh.veil(wall, u, v, width, height, tint, wall.fade * pulse * 0.65F);
        mesh.veil(wall, 0.37F - u * 0.68F, age * 0.0043F + seed, width * 0.71F, height * 0.79F,
                0x7CA6EC, wall.fade * 0.31F);
    }

    private static void drawScan(Mesh mesh, RaidSignals.Effect effect, float age, ClientLevel level) {
        WallFrame wall = frame(effect, age);
        float glint = wall.fade * (0.94F + 0.06F * (float) Math.sin(age * 0.127));
        edge(mesh, wall.left, wall.top, glint);
        edge(mesh, wall.right, wall.top, glint);
        Vec3 across = effect.cross();
        Vec3 topLeft = atY(wall.left, wall.top), topRight = atY(wall.right, wall.top);
        mesh.softRibbon(topLeft, topRight, 0.16 + 0.0007 * effect.center(age).distanceTo(mesh.camera),
                0x9DDCFF, glint * 0.26F);

        // Vertical bands lie on the world plane. They do not use the camera's right or up vectors.
        for (int i = 1; i < 11; i++) {
            double phase = i * 0.84 + age * 0.068;
            double offset = i / 11.0 + Math.sin(phase) * 0.021;
            Vec3 foot = wall.left.lerp(wall.right, offset);
            Vec3 crown = atY(foot.add(across.scale(Math.sin(phase * 0.7) * effect.width() * 0.009)), wall.top);
            Vec3 margin = across.scale(Math.max(0.7, effect.width() * (0.008 + 0.003 * Math.sin(phase))));
            float gleam = glint * (0.036F + 0.060F * (float) Math.pow(Math.cos(phase), 2));
            mesh.quad(foot.subtract(margin), foot, crown, crown.subtract(margin), 0x86BFFF, 0, gleam, gleam, 0);
            mesh.quad(foot, foot.add(margin), crown.add(margin), crown, 0x86BFFF, gleam, 0, 0, gleam);
        }

        double cameraCross = across.dot(mesh.camera.subtract(wall.left));
        int divisions = Math.max(6, (int) Math.ceil(effect.width() / 3.0));
        int first = Math.max(0, (int) Math.floor((cameraCross - 512) * divisions / effect.width()));
        int last = Math.min(divisions, (int) Math.ceil((cameraCross + 512) * divisions / effect.width()));
        Vec3 previous = null;
        for (int i = first; i <= last; i++) {
            Vec3 sample = wall.left.lerp(wall.right, i / (double) divisions);
            Vec3 ground = groundPoint(level, sample, wall.top);
            if (previous != null && ground != null) {
                float haze = (0.046F + 0.028F * (float) Math.sin(i * 0.19 - age * 0.083)) * wall.fade;
                mesh.quad(previous, ground, ground.add(0, 24, 0), previous.add(0, 24, 0),
                        0x578CFC, haze, haze, 0, 0);
                mesh.softRibbon(previous, ground, 0.44, 0x72BAFF, 0.24F * glint);
                mesh.ribbon(previous, ground, 0.06, 0xD5F3FF, 0.70F * glint, 0.70F * glint);
            }
            previous = ground;
        }
    }

    private static void edge(Mesh mesh, Vec3 bottom, double ceiling, float fade) {
        Vec3 top = atY(bottom, ceiling);
        double distance = Math.hypot(bottom.x - mesh.camera.x, bottom.z - mesh.camera.z);
        double coreWidth = Math.clamp(distance * 0.00095, 0.045, 88);
        mesh.softRibbon(bottom, top, coreWidth * 6.8, 0x508CEF, 0.24F * fade);
        mesh.softRibbon(bottom, top, coreWidth * 2.4, 0x6EBFFF, 0.55F * fade);
        mesh.ribbon(bottom, top, coreWidth * 0.52, 0xE2F8FF, 0.96F * fade, 0.96F * fade);
    }

    private static Vec3 groundPoint(ClientLevel level, Vec3 point, double top) {
        BlockPos block = BlockPos.containing(point);
        int x = block.getX();
        int z = block.getZ();
        var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) return null;
        double floor = Math.max(point.y, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1.18);
        return floor < top ? atY(point, floor) : null;
    }

    private static Vec3 atY(Vec3 point, double y) {
        return new Vec3(point.x, y, point.z);
    }

    private static void drawContact(Mesh mesh, Vec3 point, float age) {
        float alpha = Math.clamp((CONTACT_TIME - age) / 10, 0, 1) * 0.86F;
        double scale = Math.clamp(point.distanceTo(mesh.camera) / 41, 0.55, 2.8);
        Vec3 right = mesh.right(point).scale(scale * 0.58);
        Vec3 up = right.cross(point.subtract(mesh.camera)).normalize().scale(scale * 0.90);
        for (int side : new int[]{-1, 1}) {
            for (int vertical : new int[]{-1, 1}) {
                Vec3 corner = point.add(right.scale(side)).add(up.scale(vertical));
                mesh.ribbon(corner, corner.subtract(right.scale(side * 0.40)), 0.025 * scale, ICE, alpha, alpha * 0.7F);
                mesh.ribbon(corner, corner.subtract(up.scale(vertical * 0.26)), 0.025 * scale, ICE, alpha, alpha * 0.7F);
            }
        }
        mesh.spark(point, 0.095 * scale, ICE, alpha);
    }

    private static void collectSmoke(List<Puff> output, Trail trail, int id, Vec3 camera, double time) {
        Sample previous = null;
        for (Sample sample : trail.samples) {
            if (previous != null && time - sample.tick() < TRAIL_TICKS) {
                int count = Math.clamp((int) Math.ceil(previous.point().distanceTo(sample.point()) / 0.94), 1, 10);
                for (int step = 0; step < count; step++) {
                    double fraction = (step + 0.35) / count;
                    double age = time - (previous.tick() + (sample.tick() - previous.tick()) * fraction);
                    if (age <= 1 || age >= TRAIL_TICKS) continue;
                    Vec3 anchor = previous.point().lerp(sample.point(), fraction);
                    long salt = 33L * id + 827L * sample.tick() + 57L * step;
                    double windX = noise(salt, 0) - 0.5;
                    double windZ = noise(salt, 1) - 0.5;
                    double lifetime = age / TRAIL_TICKS;
                    Vec3 point = anchor.add(windX * (0.3 + age * 0.046), 0.09 + age * 0.017,
                            windZ * (0.3 + age * 0.046));
                    double depth = point.distanceToSqr(camera);
                    if (depth < 8 || depth > 315 * 315) continue;
                    double near = Math.clamp((Math.sqrt(depth) - 2.8) / 6.0, 0, 1);
                    double radius = (0.58 + 2.45 * Math.pow(lifetime, 0.73)) * (0.79 + noise(salt, 2) * 0.50);
                    double opacity = (1 - lifetime) * (1 - lifetime) * 0.69 * near;
                    double heat = Math.clamp((17 - age) / 16, 0, 1);
                    int color = blend(0xBEC9DA, 0xFFDEAA, heat);
                    float alpha = (float) (opacity * (0.73 + noise(salt, 3) * 0.27));
                    int shape = (int) (6 * noise(salt, 4));
                    double angle = Math.PI * 2 * noise(salt, 5) + age * (windX * 0.022);
                    if (alpha >= 0.018F) output.add(new Puff(point, radius, angle, shape, color, alpha, depth));
                }
            }
            previous = sample;
        }
    }

    private static double noise(long value, int channel) {
        long salt = value + 0x9E3779B97F4A7C15L * (channel + 1);
        salt = (salt ^ salt >>> 30) * 0xBF58476D1CE4E5B9L;
        salt = (salt ^ salt >>> 27) * 0x94D049BB133111EBL;
        return ((salt ^ salt >>> 31) >>> 40) / 16777216.0;
    }

    private static int blend(int first, int second, double weight) {
        int red = (int) (((first >> 16) & 255) * (1 - weight) + ((second >> 16) & 255) * weight);
        int green = (int) (((first >> 8) & 255) * (1 - weight) + ((second >> 8) & 255) * weight);
        int blue = (int) ((first & 255) * (1 - weight) + (second & 255) * weight);
        return red << 16 | green << 8 | blue;
    }

    private static void drawRocket(Mesh mesh, Trail trail, double time) {
        float since = (float) (time - trail.updated);
        boolean burning = !trail.ended && since < 10;
        if (!burning) return;
        Vec3 head = trail.samples.getLast().point();
        Vec3 direction = new Vec3(0, -1, 0);
        if (trail.samples.size() > 1) {
            var samples = trail.samples.descendingIterator();
            samples.next();
            Vec3 previous = samples.next().point();
            direction = head.subtract(previous).normalize();
            head = previous.lerp(head, Math.clamp(since / 2F, 0, 1));
        }

        double distance = head.distanceTo(mesh.camera);
        if (distance > 290) {
            double width = Math.max(0.28, distance * 0.0007);
            Sample previous = null;
            for (Sample sample : trail.samples) {
                float fade = (float) Math.clamp(1 - (time - sample.tick()) / TRAIL_TICKS, 0, 1);
                if (previous != null) mesh.softRibbon(previous.point(), sample.point(), width,
                        0xD4DDE8, fade * 0.55F);
                previous = sample;
            }
            double halo = Math.max(3, distance * 0.013);
            mesh.halo(head, halo * 1.65, AMBER, 0.48F);
            mesh.halo(head, halo, 0xFFC638, 0.93F);
            mesh.ribbon(head.subtract(direction.scale(halo * 2.4)), head, halo * .16, AMBER, 0, .95F);
            mesh.spark(head, halo * 0.36, WHITE_GOLD, 0.98F);
            return;
        }

        double flicker = 0.94 + 0.12 * Math.sin(time * 1.75);
        mesh.halo(head, 2.0 * flicker, AMBER, 0.72F);
        mesh.halo(head, 1.08 * flicker, 0xFFD04C, 0.99F);
        mesh.halo(head, 0.54, WHITE_GOLD, 0.92F);
        mesh.ribbon(head.subtract(direction.scale(2.6)), head.add(direction.scale(0.52)),
                0.24, WHITE_GOLD, 0.10F, 1.0F);
        mesh.spark(head, 0.30, 0xFFFFFF, 1.0F);
    }

    private static final class TextureMesh {
        private final Matrix4f view;
        private final Vec3 camera;
        private final BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

        private final double far;

        TextureMesh(Matrix4f view, Vec3 camera, double far) {
            this.view = view;
            this.camera = camera;
            this.far = far;
        }

        private void vertex(Vec3 point, float u, float v, int color, float alpha) {
            Vec3 offset = renderedOffset(view, point.subtract(camera), far);
            int argb = Math.round(Math.clamp(alpha, 0, 1) * 255) << 24 | color;
            out.addVertex(view, (float) offset.x, (float) offset.y, (float) offset.z).setUv(u, v).setColor(argb);
        }

        void veil(WallFrame frame, float u, float v, float width, float height, int color, float alpha) {
            int columns = Double.isFinite(far) ? (int) Math.ceil(frame.left.distanceTo(frame.right) / 80) : 1;
            int rows = Double.isFinite(far) ? Math.max(1, (int) Math.ceil((frame.top - frame.left.y) / 80)) : 1;
            for (int i = 0; i < columns; i++) {
                float a = i / (float) columns, b = (i + 1) / (float) columns;
                Vec3 left = frame.left.lerp(frame.right, a), right = frame.left.lerp(frame.right, b);
                for (int row = 0; row < rows; row++) {
                    float low = row / (float) rows, high = (row + 1) / (float) rows;
                    double bottom = left.y + (frame.top - left.y) * low;
                    double top = left.y + (frame.top - left.y) * high;
                    float lowAlpha = alpha * (.65F + .35F * low), highAlpha = alpha * (.65F + .35F * high);
                    vertex(atY(left, bottom), u + width * a, v + height * (1 - low), color, lowAlpha);
                    vertex(atY(right, bottom), u + width * b, v + height * (1 - low), color, lowAlpha);
                    vertex(atY(right, top), u + width * b, v + height * (1 - high), color, highAlpha);
                    vertex(atY(left, top), u + width * a, v + height * (1 - high), color, highAlpha);
                }
            }
        }

        void billboard(Puff puff, Vec3 horizontal, Vec3 vertical) {
            double cos = Math.cos(puff.angle);
            double sin = Math.sin(puff.angle);
            Vec3 right = horizontal.scale(cos).add(vertical.scale(sin)).scale(puff.radius);
            Vec3 up = vertical.scale(cos).subtract(horizontal.scale(sin)).scale(puff.radius);
            float left = (puff.shape % 3) / 3F + 0.0026F;
            float top = (puff.shape / 3) / 2F + 0.0039F;
            float rightU = left + 1 / 3F - 0.0052F;
            float bottom = top + 0.5F - 0.0078F;
            vertex(puff.point.subtract(right).subtract(up), left, bottom, puff.color, puff.alpha);
            vertex(puff.point.add(right).subtract(up), rightU, bottom, puff.color, puff.alpha);
            vertex(puff.point.add(right).add(up), rightU, top, puff.color, puff.alpha);
            vertex(puff.point.subtract(right).add(up), left, top, puff.color, puff.alpha);
        }

        void finish() {
            var data = out.build();
            if (data != null) BufferUploader.drawWithShader(data);
        }
    }

    private static final class Mesh {
        private final Matrix4f view;
        private final Vec3 camera;
        private final BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        private final double far;

        Mesh(Matrix4f view, Vec3 camera) { this(view, camera, Double.POSITIVE_INFINITY); }

        Mesh(Matrix4f view, Vec3 camera, double far) {
            this.view = view;
            this.camera = camera;
            this.far = far;
        }

        Vec3 right(Vec3 point) {
            Vec3 side = point.subtract(camera).cross(new Vec3(0, 1, 0)).normalize();
            return side.lengthSqr() > 0.5 ? side : new Vec3(1, 0, 0);
        }

        void vertex(Vec3 point, int color, float alpha) {
            Vec3 offset = renderedOffset(view, point.subtract(camera), far);
            int argb = Math.round(Math.clamp(alpha, 0, 1) * 255) << 24 | color;
            out.addVertex(view, (float) offset.x, (float) offset.y, (float) offset.z).setColor(argb);
        }

        void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color, float aa, float ba, float ca, float da) {
            vertex(a, color, aa);
            vertex(b, color, ba);
            vertex(c, color, ca);
            vertex(d, color, da);
        }

        void ribbon(Vec3 a, Vec3 b, double width, int color, float start, float end) {
            Vec3 side = b.subtract(a).cross(a.lerp(b, 0.5).subtract(camera)).normalize().scale(width);
            quad(a.subtract(side), a.add(side), b.add(side), b.subtract(side), color, start, start, end, end);
        }

        void softRibbon(Vec3 a, Vec3 b, double width, int color, float alpha) {
            Vec3 side = b.subtract(a).cross(a.lerp(b, 0.5).subtract(camera)).normalize().scale(width);
            quad(a.subtract(side), a, b, b.subtract(side), color, 0, alpha, alpha, 0);
            quad(a, a.add(side), b.add(side), b, color, alpha, 0, 0, alpha);
        }

        void softSpark(Vec3 point, double size, int color, float alpha) {
            Vec3 right = right(point).scale(size);
            Vec3 top = point.subtract(camera).cross(right).normalize().scale(size);
            quad(point.add(right), point.add(top), point.subtract(right), point.subtract(top),
                    color, alpha, alpha * .65F, alpha, alpha * .65F);
        }

        void spark(Vec3 point, double size, int color, float opacity) {
            Vec3 right = right(point).scale(size);
            Vec3 up = right.cross(point.subtract(camera)).normalize().scale(size);
            quad(point.add(up), point.add(right), point.subtract(up), point.subtract(right), color, opacity, opacity, opacity, opacity);
        }

        void halo(Vec3 point, double size, int color, float opacity) {
            Vec3 horizontal = right(point).scale(size);
            Vec3 vertical = horizontal.cross(point.subtract(camera)).normalize().scale(size);
            for (int i = 0; i < 12; i++) {
                double angle = i * Math.PI / 6;
                double next = angle + Math.PI / 6;
                Vec3 edge = point.add(horizontal.scale(Math.cos(angle))).add(vertical.scale(Math.sin(angle)));
                Vec3 following = point.add(horizontal.scale(Math.cos(next))).add(vertical.scale(Math.sin(next)));
                quad(point, edge, following, point, color, opacity, 0, 0, opacity);
            }
        }

        void finish() {
            var data = out.build();
            if (data != null) BufferUploader.drawWithShader(data);
        }
    }
}
