package dev.raidfrontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class BunkerHeat {
    private static final int FREEZE_SECONDS = 30 * 60;
    private static final int MAX_EXPOSURE = 45 * 60;
    private static final int WARMING_PER_SECOND = 4;

    static int advance(int exposure, boolean heated) {
        return Math.clamp(exposure + (heated ? -WARMING_PER_SECOND : 1), 0, MAX_EXPOSURE);
    }
    private static final String EXPOSURE = "BunkerColdSeconds";
    private static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(Registries.MOB_EFFECT, RaidFrontier.ID);

    private static final DeferredHolder<MobEffect, MobEffect> COLD = EFFECTS.register("freezing", () ->
            new MobEffect(MobEffectCategory.HARMFUL, 0x85BED0) {}
                    .addAttributeModifier(Attributes.MOVEMENT_SPEED, id("cold_movement"), -0.30,
                            AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
                    .addAttributeModifier(Attributes.BLOCK_BREAK_SPEED, id("cold_mining"), -0.55,
                            AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
                    .addAttributeModifier(Attributes.ATTACK_DAMAGE, id("cold_attack"), -3.0,
                            AttributeModifier.Operation.ADD_VALUE));

    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID, path); }

    static void register(IEventBus bus) { EFFECTS.register(bus); }

    private static boolean inBunker(ServerPlayer player) {
        return player.serverLevel().dimension().equals(Bunkers.KEY);
    }

    private static boolean canFreeze(ServerPlayer player) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator() && inBunker(player);
    }

    private static int seconds(ServerPlayer player) {
        return Math.clamp(PdaProfile.get(player).player(player).getInt(EXPOSURE), 0, MAX_EXPOSURE);
    }

    static int degrees(int exposure) {
        return 20 - Math.clamp(exposure, 0, MAX_EXPOSURE) / 90;
    }

    static int temperature(ServerPlayer player) { return inBunker(player) ? degrees(seconds(player)) : 20; }

    static void updateEffect(ServerPlayer player) {
        boolean frozen = canFreeze(player) && seconds(player) >= FREEZE_SECONDS;
        if (frozen && !player.hasEffect(COLD)) player.addEffect(new MobEffectInstance(COLD, -1, 0, true, false));
        if (!frozen && player.hasEffect(COLD)) player.removeEffect(COLD);
    }

    static void tick(MinecraftServer server) {
        if (server.overworld().getGameTime() % 20 != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (canFreeze(player)) {
                int time = seconds(player);
                int next = advance(time, Terminals.heated(player));
                if (next != time) PdaProfile.get(player).setting(player, EXPOSURE, next);
            }
            updateEffect(player);
        }
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidheat").requires(source -> source.hasPermission(2))
                .then(Commands.literal("reset").executes(c -> set(c.getSource().getPlayerOrException(), 0))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(c -> set(EntityArgument.getPlayer(c, "player"), 0))))
                .then(Commands.literal("set").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("minutes", IntegerArgumentType.integer(0, MAX_EXPOSURE / 60))
                                .executes(c -> set(EntityArgument.getPlayer(c, "player"), IntegerArgumentType.getInteger(c, "minutes") * 60))))));
    }

    private static int set(ServerPlayer player, int seconds) {
        PdaProfile.get(player).setting(player, EXPOSURE, seconds);
        updateEffect(player);
        Toxins.sync(player);
        player.sendSystemMessage(Component.translatable("raidfrontier.heat.set", seconds / 60));
        return 1;
    }
}
