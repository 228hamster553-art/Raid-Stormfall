package dev.raidfrontier;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

final class Toxins {
    private static final String VALUE = "RaidFrontierToxins", IMMUNE = "RaidFrontierInhibitorUntil";
    private static final String TOXIC = "RaidFrontierToxic";
    static final int OVERDOSE = 10_000;
    static final int RECOVERY = 9_500;

    static final int NO_TEMPERATURE = Integer.MIN_VALUE;

    record Reading(int darkness, boolean clock, int raidSeconds, int toxinReading, int temperature) implements CustomPacketPayload {
        static final Type<Reading> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID, "toxins"));
        static final StreamCodec<ByteBuf, Reading> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Reading::darkness,
                ByteBufCodecs.BOOL, Reading::clock, ByteBufCodecs.VAR_INT, Reading::raidSeconds,
                ByteBufCodecs.VAR_INT, Reading::toxinReading, ByteBufCodecs.VAR_INT, Reading::temperature, Reading::new);
        @Override public Type<Reading> type() { return TYPE; }
    }

    static void sync(ServerPlayer player) {
        int value = player.isCreative() || player.isSpectator() || !player.isAlive() ? 0 : basisPoints(player);
        PdaProfile profile = PdaProfile.get(player);
        boolean clock = !PdaInterference.active(player) && player.isAlive() && !player.isSpectator() && profile.has(player, FlashDrive.Driver.CLOCK);
        long deadline = clock ? RaidState.get(player.server).deadline : 0;
        int remaining = deadline > 0 ? (int) Math.max(0, (deadline - player.server.overworld().getGameTime() + 19) / 20) : -1;
        int toxin = clock && profile.hasSensor(player, FlashDrive.Sensor.TOXINS) ? value : -1;
        int temperature = clock && profile.hasSensor(player, FlashDrive.Sensor.THERMOMETER) ? BunkerHeat.temperature(player) : NO_TEMPERATURE;
        int darkness = value < 7500 ? 0 : 28 + 122 * (Math.min(value, OVERDOSE) - 7500) / 2500;
        PacketDistributor.sendToPlayer(player, new Reading(darkness, clock, remaining, toxin, temperature));
    }

    static int basisPoints(ServerPlayer player) { return Math.max(0, player.getPersistentData().getInt(VALUE)); }

    static boolean overdosed(int points, boolean wasOverdosed) {
        return points >= OVERDOSE || (wasOverdosed && points > RECOVERY);
    }

    static float damage(int points) {
        return 2.0F + Math.max(0, points - OVERDOSE) / 100.0F;
    }

    static void missileDose(ServerPlayer player, int percent) {
        debugSet(player, (int) Math.min(Integer.MAX_VALUE, basisPoints(player) + (long)ToxinIllness.increase(player,100*percent)));
    }

    static void debugSet(ServerPlayer player, int points) {
        var data = player.getPersistentData();
        data.putInt(VALUE, points);
        data.putBoolean(TOXIC, overdosed(points, data.getBoolean(TOXIC)));
        ToxinIllness.expose(player,points,0);
        sync(player);
    }

    static long immunity(ServerPlayer player) {
        return Math.max(0, player.getPersistentData().getLong(IMMUNE) - player.server.overworld().getGameTime());
    }

    static void tick(MinecraftServer server) {
        long time = server.overworld().getGameTime();
        ToxinZones zones = ToxinZones.get(server);
        RaidState raid = RaidState.get(server);
        if (raid.deadline > time && !raid.participants.isEmpty() && zones.waterGain() > 0) {
            for (ServerPlayer player : server.overworld().players()) {
                if (raid.participants.contains(player.getUUID()) && !player.isCreative()
                        && (player.isInWater() || waterAtEyes(player))) PdaAssistant.toxicWater(player);
            }
        }
        if (time % 20 != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isAlive() && !player.isCreative() && !player.isSpectator()) {
                update(player, zones, time);
            }
            sync(player);
        }
    }

    private static void update(ServerPlayer player, ToxinZones zones, long time) {
        var data = player.getPersistentData();
        int value = basisPoints(player);
        boolean overworld = player.level().dimension().equals(Level.OVERWORLD);
        int gain = 0;
        if (immunity(player) == 0) {
            gain = zones.gain(player);
            if (overworld && (player.isInWater() || waterAtEyes(player))) gain = Math.max(gain, zones.waterGain());
            if (overworld) gain = Math.max(gain, RaidWorldEvents.toxinGain(player, time));
        }
        gain=ToxinIllness.increase(player,gain);
        int next = (int) Math.clamp((long) value + (gain > 0 ? gain : -RaidSettings.TOXIN_CLEAR.get()), 0, Integer.MAX_VALUE);
        if (next != value) data.putInt(VALUE, next);
        ToxinIllness.expose(player,next,gain);
        if (next >= 2500) player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 25, next >= 9000 ? 2 : 1, true, false));
        if (next >= 5000) player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 25, next >= 9000 ? 2 : 1, true, false));
        if (next >= 7500) player.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 25, next >= 9000 ? 2 : 1, true, false));
        if (next >= OVERDOSE) player.addEffect(new MobEffectInstance(MobEffects.HUNGER, 25, 2, true, false));
        boolean toxic = overdosed(next, data.getBoolean(TOXIC));
        if (toxic != data.getBoolean(TOXIC)) data.putBoolean(TOXIC, toxic);
        if (toxic && time % 40 == 0) player.hurt(player.damageSources().wither(), damage(next));
    }

    private static boolean waterAtEyes(ServerPlayer player) {
        BlockPos pos = BlockPos.containing(player.getX(), player.getEyeY(), player.getZ());
        var fluid = player.level().getFluidState(pos);
        return fluid.is(FluidTags.WATER) && player.getEyeY() < pos.getY() + fluid.getHeight(player.level(), pos);
    }

    static final class Inhibitor extends Item {
        private final int seconds;
        Inhibitor(Properties properties) { this(properties,0); }
        Inhibitor(Properties properties,int seconds) { super(properties);this.seconds=seconds; }

        @Override public int getUseDuration(ItemStack stack, LivingEntity entity) { return 60; }
        @Override public UseAnim getUseAnimation(ItemStack stack) { return UseAnim.DRINK; }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            player.startUsingItem(hand);
            return InteractionResultHolder.consume(player.getItemInHand(hand));
        }

        @Override
        public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
            if (entity instanceof ServerPlayer player) {
                var data = player.getPersistentData();
                data.putInt(VALUE, 0);
                data.putBoolean(TOXIC, false);
                data.putLong(IMMUNE, player.server.overworld().getGameTime() + (seconds>0?seconds:RaidSettings.INHIBITOR_DURATION.get()) * 20L);
                sync(player);
                if (!player.getAbilities().instabuild) stack.shrink(1);
            }
            return stack;
        }
    }
}
