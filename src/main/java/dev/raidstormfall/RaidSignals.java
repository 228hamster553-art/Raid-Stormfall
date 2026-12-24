package dev.raidstormfall;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class RaidSignals {
    private static final int MARK_TICKS = 15 * 20;
    private static final double COVER_PROBE = 8;
    private static final double BLOCKING_DEPTH = 3 - 1e-5;
    private static final String PURSUIT = "RaidStormfallMissileUntil";
    private static final int MAX_FLIGHT = 420;
    static final int LAUNCH_HEIGHT = 400;
    private static final int DEFAULT_TICKS = 200;
    private static final int DEFAULT_TRAVEL = 96;
    private static final int DEFAULT_WIDTH = 400;
    static final int DEFAULT_FLOOR = -64;
    static final int DEFAULT_HEIGHT = 700 - DEFAULT_FLOOR;
    private static final double MAX_COORDINATE = 29_999_872;
    private static final SimpleCommandExceptionType IDENTICAL_COORDINATES =
            new SimpleCommandExceptionType(Component.translatable("raidstormfall.raidscan.identical_coordinates"));
    private static final int MAX_EFFECTS = 24;
    private static final WeakHashMap<MinecraftServer, List<Active>> ACTIVE = new WeakHashMap<>();
    private static final WeakHashMap<MinecraftServer, List<Flight>> FLIGHTS = new WeakHashMap<>();
    private static final WeakHashMap<MinecraftServer, Map<UUID, MarkedTarget>> MARKS = new WeakHashMap<>();
    private static final StreamCodec<ByteBuf, Vec3> VECTOR = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, Vec3::x, ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);

    private RaidSignals() {}

    record Effect(int id, Vec3 start, Vec3 end, int width, int height, int duration, int age) implements CustomPacketPayload {
        static final Type<Effect> TYPE = new Type<>(RaidSignals.id("field_signal"));
        static final StreamCodec<ByteBuf, Effect> CODEC = StreamCodec.of((buf, value) -> {
            ByteBufCodecs.VAR_INT.encode(buf, value.id);
            VECTOR.encode(buf, value.start);
            VECTOR.encode(buf, value.end);
            ByteBufCodecs.VAR_INT.encode(buf, value.width);
            ByteBufCodecs.VAR_INT.encode(buf, value.height);
            ByteBufCodecs.VAR_INT.encode(buf, value.duration);
            ByteBufCodecs.VAR_INT.encode(buf, value.age);
        }, buf -> new Effect(ByteBufCodecs.VAR_INT.decode(buf), VECTOR.decode(buf), VECTOR.decode(buf),
                ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf)));

        Vec3 sweep() {
            Vec3 delta = new Vec3(end.x - start.x, 0, end.z - start.z);
            return delta.lengthSqr() == 0 ? new Vec3(1, 0, 0) : delta.normalize();
        }

        Vec3 cross() {
            Vec3 sweep = sweep();
            return new Vec3(-sweep.z, 0, sweep.x);
        }

        Vec3 center(double age) {
            double progress = Math.clamp(age / duration, 0, 1);
            return start.lerp(end, progress);
        }

        AABB wall(double previousAge, double currentAge) {
            Vec3 previous = center(previousAge);
            Vec3 current = center(currentAge);
            Vec3 sweep = sweep(), across = cross();
            double marginX = Math.abs(across.x) * width / 2 + Math.abs(sweep.x) * 0.30;
            double marginZ = Math.abs(across.z) * width / 2 + Math.abs(sweep.z) * 0.30;
            return new AABB(Math.min(previous.x, current.x) - marginX, Math.min(previous.y, current.y), Math.min(previous.z, current.z) - marginZ,
                    Math.max(previous.x, current.x) + marginX, Math.max(previous.y, current.y) + height, Math.max(previous.z, current.z) + marginZ);
        }

        boolean intersects(AABB box, double previousAge, double currentAge) {
            if (!wall(previousAge, currentAge).intersects(box)) return false;
            Vec3 previous = center(previousAge);
            Vec3 current = center(currentAge);
            Vec3 offset = box.getCenter().subtract(previous);
            Vec3 along = sweep(), across = cross();
            double reach = along.dot(current.subtract(previous));
            double sweepRadius = (Math.abs(along.x) * box.getXsize() + Math.abs(along.z) * box.getZsize()) / 2;
            double crossRadius = (Math.abs(across.x) * box.getXsize() + Math.abs(across.z) * box.getZsize()) / 2;
            double forward = along.dot(offset);
            if (Math.abs(across.dot(offset)) > width / 2.0 + crossRadius) return false;
            double near = forward - sweepRadius - 0.30;
            double far = forward + sweepRadius + 0.30;
            if (far < 0 || near > reach) return false;
            if (reach < 1e-8) return true;
            double dy = current.y - previous.y;
            double bottomA = previous.y + dy * Math.clamp(near / reach, 0, 1);
            double bottomB = previous.y + dy * Math.clamp(far / reach, 0, 1);
            return box.maxY >= Math.min(bottomA, bottomB) && box.minY <= Math.max(bottomA, bottomB) + height;
        }
        @Override public Type<Effect> type() { return TYPE; }
    }

    record Contact(int id, Vec3 position) implements CustomPacketPayload {
        static final Type<Contact> TYPE = new Type<>(RaidSignals.id("field_contact"));
        static final StreamCodec<ByteBuf, Contact> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Contact::id, VECTOR, Contact::position, Contact::new);
        @Override public Type<Contact> type() { return TYPE; }
    }

    record RocketFrame(int id, Vec3 position, boolean ended, boolean launch) implements CustomPacketPayload {
        static final Type<RocketFrame> TYPE = new Type<>(RaidSignals.id("rocket_frame"));
        static final StreamCodec<ByteBuf, RocketFrame> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, RocketFrame::id, VECTOR, RocketFrame::position,
                ByteBufCodecs.BOOL, RocketFrame::ended, ByteBufCodecs.BOOL, RocketFrame::launch, RocketFrame::new);
        @Override public Type<RocketFrame> type() { return TYPE; }
    }

    record Impact(int seed) implements CustomPacketPayload {
        static final Type<Impact> TYPE = new Type<>(RaidSignals.id("rocket_impact"));
        static final StreamCodec<ByteBuf, Impact> CODEC = ByteBufCodecs.VAR_INT.map(Impact::new, Impact::seed);
        @Override public Type<Impact> type() { return TYPE; }
    }

    record Mark(int entityId, long expiresAt) implements CustomPacketPayload {
        static final Type<Mark> TYPE = new Type<>(RaidSignals.id("scan_mark"));
        static final StreamCodec<ByteBuf, Mark> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Mark::entityId, ByteBufCodecs.VAR_LONG, Mark::expiresAt, Mark::new);
        @Override public Type<Mark> type() { return TYPE; }
    }

    record Tint(int entityId, long expiresAt) implements CustomPacketPayload {
        static final Type<Tint> TYPE = new Type<>(RaidSignals.id("rocket_tint"));
        static final StreamCodec<ByteBuf, Tint> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Tint::entityId, ByteBufCodecs.VAR_LONG, Tint::expiresAt, Tint::new);
        @Override public Type<Tint> type() { return TYPE; }
    }

    record Flash(Vec3 position) implements CustomPacketPayload {
        static final Type<Flash> TYPE = new Type<>(RaidSignals.id("rocket_flash"));
        static final StreamCodec<ByteBuf, Flash> CODEC = VECTOR.map(Flash::new, Flash::position);
        @Override public Type<Flash> type() { return TYPE; }
    }

    private record MarkedTarget(ServerLevel level, ServerPlayer player, Vec3 sweep, RaidOperations.Rocket rocket, long raid, long expiresAt) {}

    private static final class Flight {
        final ServerLevel level;
        final UUID target;
        final RaidOperations.Rocket rocket;
        final long raid;
        final int id;
        Vec3 position;
        Vec3 velocity;
        int age;

        Flight(ServerPlayer target, Vec3 origin, RaidOperations.Rocket rocket, long raid) {
            level = target.serverLevel();
            this.target = target.getUUID();
            this.rocket = rocket;
            this.raid = raid;
            id = ++sequence;
            position = origin;
            velocity = target.getEyePosition().subtract(origin).normalize().scale(1.05);
        }
    }

    private record Active(ServerLevel level, UUID owner, long started, Effect effect, RaidOperations.Rocket rocket,
                          long raid, Set<UUID> detections, Set<UUID> warned) {}
    private static int sequence;

    static void network(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("8");
        registrar.playToClient(MissileZoneBorders.TYPE, MissileZoneBorders.CODEC,
                (packet, context) -> RaidSignalsClient.receive(packet));
        registrar.playToClient(Effect.TYPE, Effect.CODEC, (packet, context) -> RaidSignalsClient.receive(packet));
        registrar.playToClient(Contact.TYPE, Contact.CODEC, (packet, context) -> RaidSignalsClient.receive(packet));
        registrar.playToClient(RocketFrame.TYPE, RocketFrame.CODEC, (packet, context) -> RaidSignalsClient.receive(packet));
        registrar.playToClient(Mark.TYPE, Mark.CODEC, (packet, context) -> RaidSignalsClient.receive(packet));
        registrar.playToClient(Tint.TYPE, Tint.CODEC, (packet, context) -> RaidSignalsClient.receive(packet));
        registrar.playToClient(Flash.TYPE, Flash.CODEC, (packet, context) -> RaidSignalsClient.receive(packet));
        registrar.playToClient(Impact.TYPE, Impact.CODEC, (packet, context) -> RaidSignalImpact.receive(packet));
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidscan")
                .requires(source -> source.hasPermission(2))
                .executes(context -> defaultScan(context.getSource().getPlayerOrException(), DEFAULT_TRAVEL, DEFAULT_WIDTH))
                .then(Commands.argument("radius", IntegerArgumentType.integer(8, 192))
                        .executes(context -> defaultScan(context.getSource().getPlayerOrException(),
                                IntegerArgumentType.getInteger(context, "radius"),
                                2 * IntegerArgumentType.getInteger(context, "radius"))))
                .then(axis("x", true))
                .then(axis("z", false)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> axis(String name, boolean alongX) {
        var bottom = Commands.argument("bottomY", IntegerArgumentType.integer(-2048, 2048))
                .executes(context -> routeScan(context, alongX, IntegerArgumentType.getInteger(context, "width"),
                        IntegerArgumentType.getInteger(context, "height"), IntegerArgumentType.getInteger(context, "bottomY")));
        var height = Commands.argument("height", IntegerArgumentType.integer(16, 1536))
                .executes(context -> routeScan(context, alongX, IntegerArgumentType.getInteger(context, "width"),
                        IntegerArgumentType.getInteger(context, "height"), DEFAULT_FLOOR))
                .then(bottom);
        var width = Commands.argument("width", IntegerArgumentType.integer(16, 10000))
                .executes(context -> routeScan(context, alongX, IntegerArgumentType.getInteger(context, "width"),
                        DEFAULT_HEIGHT, DEFAULT_FLOOR))
                .then(height);
        return Commands.literal(name)
                .then(Commands.argument("from", DoubleArgumentType.doubleArg(-MAX_COORDINATE, MAX_COORDINATE))
                        .then(Commands.argument("to", DoubleArgumentType.doubleArg(-MAX_COORDINATE, MAX_COORDINATE))
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 300))
                                        .executes(context -> routeScan(context, alongX, DEFAULT_WIDTH, DEFAULT_HEIGHT,
                                                DEFAULT_FLOOR))
                                        .then(width))));
    }

    private static int routeScan(CommandContext<CommandSourceStack> context, boolean alongX,
                                 int width, int height, int bottom) throws CommandSyntaxException {
        double from = DoubleArgumentType.getDouble(context, "from");
        double to = DoubleArgumentType.getDouble(context, "to");
        if (from == to) throw IDENTICAL_COORDINATES.create();
        return scan(context.getSource().getPlayerOrException(), alongX, from, to, width, height, bottom,
                20 * IntegerArgumentType.getInteger(context, "seconds"));
    }

    private static int defaultScan(ServerPlayer player, int travel, int width) {
        double center = player.getX();
        return scan(player, true, center - travel, center + travel, width, DEFAULT_HEIGHT,
                DEFAULT_FLOOR, DEFAULT_TICKS);
    }

    private static ResourceLocation id(String key) {
        return ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, key);
    }

    private static int scan(ServerPlayer player, boolean alongX, double from, double to, int width, int height, int bottom, int duration) {
        ServerLevel level = player.serverLevel();
        Vec3 center = player.position();
        Vec3 start = alongX ? new Vec3(from, bottom, center.z) : new Vec3(center.x, bottom, from);
        Vec3 end = alongX ? new Vec3(to, bottom, center.z) : new Vec3(center.x, bottom, to);
        if (!start(level, player.getUUID(), start, end, width, height, duration, RaidOperations.Rocket.STANDARD, 0)) return 0;
        level.playSound(null, center.x, center.y, center.z, SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.7F, 1.15F);
        return 1;
    }

    static boolean scheduled(ServerLevel level, net.minecraft.nbt.CompoundTag plan, long raid) {
        Vec3 start = RaidOperations.point(plan, "A");
        Vec3 destination = RaidOperations.point(plan, "B");
        int duration = (int) Math.ceil(20 * start.distanceTo(destination) / plan.getDouble("Speed"));
        return start(level, null, start, destination, plan.getInt("Width"), plan.getInt("Height"),
                Math.max(1, duration), RaidOperations.Rocket.read(plan.getCompound("Payload")), raid);
    }

    private static boolean start(ServerLevel level, UUID owner, Vec3 start, Vec3 end, int width, int height, int duration,
                                 RaidOperations.Rocket rocket, long raid) {
        if (resetting(level)) return false;
        var scans = ACTIVE.computeIfAbsent(level.getServer(), ignored -> new ArrayList<>());
        if (scans.size() >= MAX_EFFECTS) return false;
        Effect effect = new Effect(++sequence, start, end, width, height, duration, 0);
        Active active = new Active(level, owner, level.getGameTime(), effect, rocket, raid, new HashSet<>(), new HashSet<>());
        scans.add(active);
        detect(active, 0, 0);
        broadcast(active, 0);
        return true;
    }

    private static void detect(Active active, int previousAge, int currentAge) {
        for (ServerPlayer player : active.level.players()) {
            if (!player.isAlive() || player.isSpectator()) continue;
            if (!active.warned.contains(player.getUUID()) && nearScanner(player, active.effect, currentAge)
                    && PdaAssistant.enabled(player)) {
                active.warned.add(player.getUUID());
                PdaAssistant.alert(player, "scanner");
            }
            if (active.detections.contains(player.getUUID()) || !eligible(player, active.raid)) continue;
            if (!active.effect.intersects(player.getBoundingBox(), previousAge, currentAge) || behindCover(active, player)) continue;
            active.detections.add(player.getUUID());
            mark(active, player);
        }
    }

    private static boolean ongoing(ServerLevel level, long raid) {
        if (raid == 0) return true;
        RaidState state = RaidState.get(level.getServer());
        return state.serial == raid && level.getServer().overworld().getGameTime() < state.deadline;
    }

    private static boolean eligible(ServerPlayer player, long raid) {
        return raid == 0 || (ongoing(player.serverLevel(), raid)
                && RaidState.get(player.server).participants.contains(player.getUUID()));
    }

    private static boolean behindCover(Active active, ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        double roofLimit = active.level.getMaxBuildHeight();
        if (eye.y < roofLimit) {
            Vec3 above = new Vec3(eye.x, roofLimit, eye.z);
            if (active.level.clip(new ClipContext(eye, above, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.BLOCK) return true;
        }

        // Thick walls on the scanner-facing side also provide cover.
        Vec3 offset = active.effect.sweep().scale(-COVER_PROBE);
        Vec3 torso = player.getBoundingBox().getCenter();
        return SpeechOcclusion.wallDepth(active.level, eye.add(offset), eye, BLOCKING_DEPTH) >= BLOCKING_DEPTH
                && SpeechOcclusion.wallDepth(active.level, torso.add(offset), torso, BLOCKING_DEPTH) >= BLOCKING_DEPTH;
    }

    private static void mark(Active active, ServerPlayer player) {
        var server = active.level.getServer();
        var flights = FLIGHTS.get(server);
        if (flights != null && flights.stream().anyMatch(flight -> flight.target.equals(player.getUUID()))) return;

        var marks = MARKS.computeIfAbsent(server, ignored -> new HashMap<>());
        long expiresAt = active.level.getGameTime() + MARK_TICKS;
        var mark = new MarkedTarget(active.level, player, active.effect.sweep(), active.rocket, active.raid, expiresAt);
        if (marks.putIfAbsent(player.getUUID(), mark) != null) return;
        sendMark(player, expiresAt);

        ServerPlayer owner = active.owner == null ? null : server.getPlayerList().getPlayer(active.owner);
        if (owner != null && owner != player && owner.serverLevel() == active.level) {
            PacketDistributor.sendToPlayer(owner, new Contact(player.getId(), player.getBoundingBox().getCenter()));
        }
    }

    private static void sendMark(ServerPlayer player, long expiresAt) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new Mark(player.getId(), expiresAt));
    }

    private static void advanceMarks(MinecraftServer server) {
        var marks = MARKS.get(server);
        if (marks == null) return;
        var iterator = marks.values().iterator();
        while (iterator.hasNext()) {
            MarkedTarget mark = iterator.next();
            ServerPlayer target = mark.player;
            boolean connected = server.getPlayerList().getPlayer(target.getUUID()) == target;
            if (!connected || target.serverLevel() != mark.level || !target.isAlive() || target.isSpectator()
                    || resetting(mark.level) || !eligible(target, mark.raid)) {
                if (connected && target.serverLevel() == mark.level) sendMark(target, 0);
                iterator.remove();
                continue;
            }
            long remaining = mark.expiresAt - mark.level.getGameTime();
            if (remaining <= 0) {
                iterator.remove();
                launch(target, mark.sweep, mark.rocket, mark.raid);
            } else if (remaining % 20 == 0) {
                sendMark(target, mark.expiresAt);
            }
        }
        if (marks.isEmpty()) MARKS.remove(server);
    }

    private static void launch(ServerPlayer target, Vec3 sweep, RaidOperations.Rocket rocket, long raid) {
        ServerLevel level = target.serverLevel();
        var flights = FLIGHTS.computeIfAbsent(level.getServer(), ignored -> new ArrayList<>());
        Vec3 cross = new Vec3(sweep.z, 0, -sweep.x);
        Vec3 entry = target.position().add(sweep.scale(-24)).add(cross.scale(18));
        Vec3 origin = rocket.origin() != null ? rocket.origin() : entry.add(0, LAUNCH_HEIGHT, 0);
        Flight flight = new Flight(target, origin, rocket, raid);
        flights.add(flight);
        PdaAssistant.rocket(target, rocket.kind());
        sendFrame(flight, false);
    }

    private static boolean advance(Flight flight) {
        ServerLevel level = flight.level;
        ServerPlayer target = level.getServer().getPlayerList().getPlayer(flight.target);
        if (flight.rocket.kind() == RaidOperations.Kind.ZONE) return advancePursuit(flight, target);
        if (target == null || !eligible(target, flight.raid) || target.serverLevel() != level || !target.isAlive() || target.isSpectator()
                || resetting(level) || ++flight.age > (flight.rocket.origin() == null ? MAX_FLIGHT : 12000)) {
            sendFrame(flight, true);
            return false;
        }
        double speed = Math.min(3.05, 1.05 + flight.age * 0.065);
        Vec3 aim = target.getBoundingBox().getCenter().add(target.getDeltaMovement().scale(0.65));
        var steering = RocketFlightPath.steer(level, flight.position, aim, flight.velocity, speed, flight.age, flight.id, target);
        flight.velocity = steering.velocity();
        Vec3 next = flight.position.add(flight.velocity);
        var block = RocketFlightPath.cast(level, flight.position, next, target);
        Vec3 end = block == null ? next : block.getLocation();
        Vec3 impact = end;
        ServerPlayer struck = null;
        // Each launched missile owns its target. Other players keep their independent flights.
        AABB hitbox = target.getBoundingBox().inflate(0.48);
        Vec3 hit = hitbox.contains(flight.position) ? flight.position : hitbox.clip(flight.position, end).orElse(null);
        if (hit != null) {
            impact = hit;
            struck = target;
        }

        flight.position = impact;
        if (struck != null || block != null && block.getType() == HitResult.Type.BLOCK) {
            sendFrame(flight, true);
            explode(flight, impact, struck);
            return false;
        }
        if (flight.age % 2 == 0) sendFrame(flight, false);
        return true;
    }

    static void pursue(ServerPlayer player, Vec3 origin) {
        player.getPersistentData().putLong(PURSUIT, player.server.overworld().getGameTime()
                + (origin == null ? MAX_FLIGHT : 12000));
        var rocket = origin == null ? RaidOperations.Rocket.ZONE
                : new RaidOperations.Rocket(RaidOperations.Kind.ZONE, false, 0, origin);
        launch(player, new Vec3(1, 0, 0), rocket, 0);
    }

    static boolean finishOutstandingPursuit(ServerPlayer player) {
        long due = player.getPersistentData().getLong(PURSUIT);
        if (due == 0) return false;
        if (!player.isAlive()) player.getPersistentData().remove(PURSUIT);
        else if (player.server.overworld().getGameTime() >= due) finishPursuit(player);
        return true;
    }

    static void finishPursuit(ServerPlayer player) {
        if (!player.getPersistentData().contains(PURSUIT)) return;
        player.getPersistentData().remove(PURSUIT);
        kill(player);
    }

    private static boolean advancePursuit(Flight flight, ServerPlayer target) {
        if (target == null || !target.getPersistentData().contains(PURSUIT) || !target.isAlive()) {
            sendFrame(flight, true);
            return false;
        }
        Vec3 aim = target.getBoundingBox().getCenter();
        Vec3 delta = aim.subtract(flight.position);
        if (target.serverLevel() != flight.level) {
            sendFrame(flight, true);
            finishPursuit(target);
            return false;
        }
        int age = ++flight.age;
        double step = Math.min(7.5, 1.6 + age * 0.12);
        if (delta.lengthSqr() <= step * step || age >= (flight.rocket.origin() == null ? MAX_FLIGHT : 12000)) {
            flight.position = aim;
            sendFrame(flight, true);
            explode(flight, aim, target);
            return false;
        }
        flight.velocity = RocketFlightPath.steer(flight.level, flight.position, aim, flight.velocity,
                step, age, flight.id, target).velocity();
        flight.position = flight.position.add(flight.velocity);
        if (age % 2 == 0) sendFrame(flight, false);
        return true;
    }

    private static void explode(Flight flight, Vec3 position, ServerPlayer struck) {
        ServerLevel level = flight.level;
        burst(level, position);
        sendDistantFlash(level, position);
        if (struck != null) {
            PacketDistributor.sendToPlayer(struck, new Impact(flight.id));
            switch (flight.rocket.kind()) {
                case BLAST -> kill(struck);
                case MARK -> MissileIllumination.apply(struck, flight.rocket.amount());
                case TOXIN -> Toxins.missileDose(struck, flight.rocket.amount());
                case EMP -> PdaInterference.jam(struck, flight.rocket.amount());
                case ZONE -> finishPursuit(struck);
                case STANDARD -> {}
            }
        }
        if (flight.rocket.kind() == RaidOperations.Kind.BLAST && flight.rocket.breaksBlocks()) {
            level.explode(null, position.x, position.y, position.z, 3.2F, Level.ExplosionInteraction.TNT);
        }
    }

    private static void kill(ServerPlayer player) {
        if (!player.isAlive()) return;
        player.setHealth(0);
        player.die(player.damageSources().genericKill());
    }

    private static void burst(ServerLevel level, Vec3 position) {
        double x = position.x;
        double y = position.y;
        double z = position.z;
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, x, y, z, 1, 0, 0, 0, 0);
        level.sendParticles(ParticleTypes.FLASH, x, y, z, 1, 0, 0, 0, 0);
        level.sendParticles(ParticleTypes.FIREWORK, x, y, z, 48, 0.65, 0.58, 0.65, 0.16);
        level.playSound(null, x, y, z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 3.2F, 0.78F);
        level.playSound(null, x, y, z, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 2.0F, 0.92F);
    }

    private static void sendDistantFlash(ServerLevel level, Vec3 position) {
        var packet = new Flash(position);
        for (ServerPlayer viewer : level.players()) {
            PacketDistributor.sendToPlayer(viewer, packet);
        }
    }

    private static boolean resetting(ServerLevel level) {
        return level.dimension().equals(Level.OVERWORLD) && WorldSnapshots.blocksRaid(level.getServer());
    }

    private static void sendFrame(Flight flight, boolean ended) {
        var packet = new RocketFrame(flight.id, flight.position, ended, flight.age == 0 && !ended);
        for (ServerPlayer viewer : flight.level.players()) PacketDistributor.sendToPlayer(viewer, packet);
    }

    private static void broadcast(Active active, int age) {
        Effect effect = active.effect;
        Effect packet = new Effect(effect.id, effect.start, effect.end, effect.width, effect.height, effect.duration, age);
        for (ServerPlayer viewer : active.level.players()) PacketDistributor.sendToPlayer(viewer, packet);
    }

    private static boolean nearScanner(ServerPlayer viewer, Effect effect, int age) {
        Vec3 center = effect.center(age);
        Vec3 offset = viewer.position().subtract(center);
        double along = offset.dot(effect.sweep());
        double sideways = Math.max(0, Math.abs(offset.dot(effect.cross())) - effect.width() / 2.0);
        double vertical = Math.max(0, Math.max(-offset.y, offset.y - effect.height()));
        return along * along + sideways * sideways + vertical * vertical <= 300 * 300;
    }

    static void tick(MinecraftServer server) {
        var flights = FLIGHTS.get(server);
        if (flights != null) {
            flights.removeIf(flight -> !advance(flight));
            if (flights.isEmpty()) FLIGHTS.remove(server);
        }
        advanceMarks(server);
        var effects = ACTIVE.get(server);
        if (effects == null) return;
        var iterator = effects.iterator();
        while (iterator.hasNext()) {
            Active active = iterator.next();
            int age = (int) (active.level.getGameTime() - active.started);
            if (resetting(active.level) || !ongoing(active.level, active.raid)) {
                Effect effect = active.effect;
                var stop = new Effect(effect.id, effect.start, effect.end, effect.width, effect.height, effect.duration, -1);
                for (ServerPlayer viewer : active.level.players()) PacketDistributor.sendToPlayer(viewer, stop);
                iterator.remove();
                continue;
            }
            detect(active, Math.max(0, age - 1), age);
            if (age >= active.effect.duration) {
                iterator.remove();
            } else if (age > 0 && age % 20 == 0) {
                broadcast(active, age);
            }
        }
        if (effects.isEmpty()) ACTIVE.remove(server);
    }
}
