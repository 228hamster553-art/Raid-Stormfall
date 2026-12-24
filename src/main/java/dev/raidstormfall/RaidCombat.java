package dev.raidstormfall;

import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

final class RaidCombat {
    private static final long COOLDOWN_TICKS = 30 * 20L;
    private static final String UNTIL = "PvpCombatUntil";

    private RaidCombat() {}

    static void hit(LivingDamageEvent.Post event) {
        if (event.getNewDamage() <= 0 || !(event.getEntity() instanceof ServerPlayer victim)
                || !(event.getSource().getEntity() instanceof ServerPlayer attacker)
                || victim.getUUID().equals(attacker.getUUID())) return;
        long now = attacker.server.overworld().getGameTime();
        tag(attacker, now);
        tag(victim, now);
    }

    static void knockout(ServerPlayer attacker,ServerPlayer victim){
        if(attacker==victim)return;
        long now=attacker.server.overworld().getGameTime();
        tag(attacker,now);tag(victim,now);
    }

    private static void tag(ServerPlayer player, long now) {
        var data = PdaProfile.get(player);
        var profile = data.player(player);
        boolean started = seconds(profile.getLong(UNTIL), now) == 0;
        profile.putLong(UNTIL, now + COOLDOWN_TICKS);
        data.setDirty();
        if (started && player.isAlive()) HudNotices.send(player, UiText.component("combat.started"));
    }

    static long remaining(ServerPlayer player) {
        return seconds(PdaProfile.get(player).player(player).getLong(UNTIL), player.server.overworld().getGameTime());
    }

    static long seconds(long until, long now) { return until <= now ? 0 : (until - now + 19) / 20; }

    static void logout(ServerPlayer player) {
        if (player.server.isStopped() || !player.isAlive() || remaining(player) == 0) return;

        var profiles = PdaProfile.get(player);
        profiles.player(player).remove(UNTIL);
        profiles.setDirty();

        // Clear items before vanilla saves the disconnect, including when keepInventory is enabled.
        var menu = player.containerMenu;
        menu.setCarried(ItemStack.EMPTY);
        player.inventoryMenu.setCarried(ItemStack.EMPTY);
        player.inventoryMenu.getCraftSlots().clearContent();
        if (menu instanceof OrdersMenu orders) orders.discardDraft();
        if (menu instanceof PdaSlotsMenu slots) slots.discardUpload();
        player.closeContainer();
        player.getInventory().clearContent();
        profiles.slots(player).clearContent();
        player.setExperienceLevels(0);
        player.setExperiencePoints(0);
        player.totalExperience = 0;

        Raids.death(player);
        player.kill();
    }
}
