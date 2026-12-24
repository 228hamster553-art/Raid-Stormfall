package dev.raidstormfall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

final class PdaTeams extends SavedData {
    private static final Factory<PdaTeams> FACTORY = new Factory<>(PdaTeams::new, PdaTeams::load, null);
    private record Team(UUID id, UUID leader, LinkedHashMap<UUID, String> members) {}
    private record Invite(UUID leader, long expires) {}
    private final Map<UUID, Team> membership = new HashMap<>();
    private final Map<UUID, Invite> invitations = new HashMap<>();

    static PdaTeams get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_pda_teams");
    }

    static boolean equipped(ServerPlayer player) {
        return FieldTerminal.hasFirmware(player,"group");
    }

    UUID groupId(UUID player) {
        Team team=membership.get(player);
        return team==null?null:team.id;
    }

    boolean sameGroup(UUID first, UUID second) {
        Team team = membership.get(first);
        return team != null && team == membership.get(second);
    }

    void act(ServerPlayer player, String action, String text) {
        if (!equipped(player)) return;
        UUID id = player.getUUID();
        Team team = membership.get(id);
        switch (action) {
            case "create" -> {
                if (team != null) return;
                var members = new LinkedHashMap<UUID, String>();
                members.put(id, player.getDisplayName().getString());
                membership.put(id, new Team(UUID.randomUUID(),id, members));
                setDirty();
                PdaAssistant.alert(player, "team_leader");
            }
            case "invite" -> {
                if (team == null || !team.leader.equals(id) || team.members.size() >= 8) return;
                String code = text.strip();
                for (ServerPlayer target : player.server.getPlayerList().getPlayers()) {
                    if (target == player || !equipped(target) || membership.containsKey(target.getUUID())
                            || !FieldTerminal.approvedPair(player,target) || !FieldTerminal.code(target).equalsIgnoreCase(code)) continue;
                    invitations.put(target.getUUID(), new Invite(id, player.server.overworld().getGameTime() + 1200));
                    PdaAssistant.alert(target, "team_invited");
                    FieldTerminal.groupInvitation(target);
                    HudNotices.send(player, UiText.component("module.invited"));
                    return;
                }
                HudNotices.send(player, UiText.component("module.code_missing"));
            }
            case "accept" -> {
                Invite invitation = invitations.remove(id);
                if (team != null || invitation == null || invitation.expires < player.server.overworld().getGameTime()) return;
                Team other = membership.get(invitation.leader);
                if (other == null || !other.leader.equals(invitation.leader) || other.members.size() >= 8) return;
                other.members.put(id, player.getDisplayName().getString());
                membership.put(id, other);
                setDirty();
            }
            case "reject" -> invitations.remove(id);
            case "leave" -> {
                if (team == null) return;
                if (team.leader.equals(id) && team.members.size() > 1) {
                    HudNotices.send(player, UiText.component("module.transfer_first"));
                    return;
                }
                removeMember(team, id);
                setDirty();
            }
            case "kick", "leader" -> {
                if (team == null || !team.leader.equals(id)) return;
                UUID target;
                try { target = UUID.fromString(text); } catch (IllegalArgumentException invalid) { return; }
                if (target.equals(id) || !team.members.containsKey(target)) return;
                var online = player.server.getPlayerList().getPlayer(target);
                if (action.equals("kick")) {
                    removeMember(team, target);
                    if (online != null) PdaAssistant.alert(online, "team_kicked");
                    else flagOffline(target, "team_kicked");
                } else {
                    Team next = new Team(team.id,target, team.members);
                    next.members.keySet().forEach(member -> membership.put(member, next));
                    if (online != null) PdaAssistant.alert(online, "team_leader");
                    else flagOffline(target, "team_leader");
                }
                setDirty();
            }
            default -> {}
        }
    }

    private void removeMember(Team team, UUID member) {
        team.members.remove(member);
        membership.remove(member);
    }

    private final Map<UUID, String> pendingNotice = new HashMap<>();

    private void flagOffline(UUID target, String message) { pendingNotice.put(target, message); }

    void login(ServerPlayer player) {
        String message = pendingNotice.remove(player.getUUID());
        if (message != null) {
            PdaAssistant.alert(player, message);
            setDirty();
        }
    }

    CompoundTag view(ServerPlayer player) {
        var tag = new CompoundTag();
        if (!equipped(player)) return tag;
        UUID id = player.getUUID();
        tag.putString("Code", FieldTerminal.code(player));
        Invite invite = invitations.get(id);
        if (invite != null && invite.expires >= player.server.overworld().getGameTime()) {
            Team sender = membership.get(invite.leader);
            if (sender != null && sender.leader.equals(invite.leader)) tag.putString("Invite", sender.members.get(sender.leader));
        } else invitations.remove(id);
        Team team = membership.get(id);
        if (team == null) return tag;
        tag.putBoolean("Leader", team.leader.equals(id));
        var list = new ListTag();
        team.members.forEach((member, name) -> {
            var row = new CompoundTag();
            row.putString("Id", member.toString());
            row.putString("Name", name);
            row.putBoolean("Self", member.equals(id));
            row.putBoolean("Leader", member.equals(team.leader));
            list.add(row);
        });
        tag.put("Members", list);
        return tag;
    }

    int[] visible(ServerPlayer viewer) {
        Team team = membership.get(viewer.getUUID());
        if (team == null || !equipped(viewer)) return new int[0];
        var ids = new ArrayList<Integer>();
        for (UUID member : team.members.keySet()) {
            var player = viewer.server.getPlayerList().getPlayer(member);
            if (player != null && player != viewer && equipped(player) && player.isAlive() && player.serverLevel() == viewer.serverLevel()) ids.add(player.getId());
        }
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    private static PdaTeams load(CompoundTag root, HolderLookup.Provider lookup) {
        var teams = new PdaTeams();
        for (Tag entry : root.getList("Teams", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) entry;
            if (!row.hasUUID("Leader")) continue;
            var members = new LinkedHashMap<UUID,String>();
            for (Tag member : row.getList("Members", Tag.TAG_COMPOUND)) {
                CompoundTag data = (CompoundTag) member;
                if (data.hasUUID("Id")) members.put(data.getUUID("Id"), data.getString("Name"));
            }
            UUID leader = row.getUUID("Leader");
            if (!members.containsKey(leader)) continue;
            var team = new Team(row.hasUUID("TeamId")?row.getUUID("TeamId"):leader,leader, members);
            members.keySet().forEach(member -> teams.membership.put(member, team));
        }
        for (Tag entry : root.getList("Pending", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) entry;
            if (row.hasUUID("Id")) teams.pendingNotice.put(row.getUUID("Id"), row.getString("Text"));
        }
        return teams;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider lookup) {
        ListTag list = new ListTag();
        for (Team team : membership.values().stream().distinct().toList()) {
            var row = new CompoundTag();
            row.putUUID("Leader", team.leader);
            row.putUUID("TeamId",team.id);
            var members = new ListTag();
            team.members.forEach((id, name) -> {
                var member = new CompoundTag();
                member.putUUID("Id", id); member.putString("Name", name);
                members.add(member);
            });
            row.put("Members", members);
            list.add(row);
        }
        root.put("Teams", list);
        var pending = new ListTag();
        pendingNotice.forEach((id, text) -> {
            var row = new CompoundTag();
            row.putUUID("Id", id); row.putString("Text", text);
            pending.add(row);
        });
        root.put("Pending", pending);
        return root;
    }
}
