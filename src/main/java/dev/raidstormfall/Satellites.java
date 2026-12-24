package dev.raidstormfall;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class Satellites extends SavedData {
    static final int COLUMNS = 192, ROWS = 96, SLOTS = 3;
    private static final int MAX_PRESETS = 256;
    static final int BLUE = 0x65B4FF;
    static final String EMPTY = "0".repeat(COLUMNS * ROWS);
    private static final int TRAIN_START = (ROWS / 2) * COLUMNS + COLUMNS / 2 - 6;
    static final String TRAIN = EMPTY.substring(0, TRAIN_START) + "1010101010101" + EMPTY.substring(TRAIN_START + 13);
    private static final Factory<Satellites> FACTORY = new Factory<>(Satellites::new, Satellites::load, null);
    private final Formation[] formations = defaults();
    private final Map<String, Formation> presets = new TreeMap<>();
    private int revision;

    record Formation(boolean enabled, String stars, double azimuth, double elevation, double speed,
                     double spacing, double size, int color, long epoch, boolean dome) {
        CompoundTag tag() {
            var tag = new CompoundTag();
            tag.putBoolean("Enabled", enabled);
            tag.putByteArray("Stars", pack(stars));
            tag.putBoolean("Dome", dome);
            tag.putDouble("Azimuth", azimuth);
            tag.putDouble("Elevation", elevation);
            tag.putDouble("Speed", speed);
            tag.putDouble("Spacing", spacing);
            tag.putDouble("Size", size);
            tag.putInt("Color", color);
            tag.putLong("Epoch", epoch);
            return tag;
        }

        static Formation read(CompoundTag t) {
            var formation = new Formation(t.getBoolean("Enabled"), t.contains("Stars", Tag.TAG_BYTE_ARRAY)
                    ? unpack(t.getByteArray("Stars")) : expandGrid(t.getString("Stars")), t.getDouble("Azimuth"),
                    t.getDouble("Elevation"), t.getDouble("Speed"), t.getDouble("Spacing"), t.getDouble("Size"),
                    t.getInt("Color"), t.getLong("Epoch"), t.getBoolean("Dome"));
            if (formation.stars.length() != COLUMNS * ROWS || !formation.stars.matches("[01]+")
                    || !between(formation.azimuth, 0, 360) || !between(formation.elevation, 5, 85)
                    || !between(formation.speed, -20, 20) || !between(formation.spacing, .2, 6)
                    || !(formation.size > 0) || formation.color < 0 || formation.color > 0xFFFFFF) {
                throw new IllegalArgumentException("Invalid satellite formation");
            }
            return formation;
        }

        private static boolean between(double value, double min, double max) {
            return value >= min && value <= max;
        }
    }

    private static byte[] pack(String stars) {
        var bits = new java.util.BitSet(COLUMNS * ROWS);
        for (int i = stars.indexOf('1'); i >= 0; i = stars.indexOf('1', i + 1)) bits.set(i);
        return bits.toByteArray();
    }

    private static String unpack(byte[] encoded) {
        if (encoded.length > (COLUMNS * ROWS + 7) / 8) throw new IllegalArgumentException("Invalid star field");
        var stars = EMPTY.toCharArray();
        var bits = java.util.BitSet.valueOf(encoded);
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) stars[i] = '1';
        return new String(stars);
    }

    private static String expandGrid(String pattern) {
        int oldColumns = switch (pattern.length()) {
            case 135 -> 15;
            case 527 -> 31;
            case 1377 -> 51;
            default -> 0;
        };
        if (oldColumns == 0) return pattern;
        int oldRows = pattern.length() / oldColumns;
        char[] expanded = EMPTY.toCharArray();
        int columnOffset = COLUMNS / 2 - oldColumns / 2;
        int rowOffset = ROWS / 2 - oldRows / 2;
        for (int row = 0; row < oldRows; row++) {
            int from = row * oldColumns;
            pattern.getChars(from, from + oldColumns, expanded, (row + rowOffset) * COLUMNS + columnOffset);
        }
        return new String(expanded);
    }

    static Formation[] defaults() {
        return new Formation[] {
                new Formation(true, TRAIN, 35, 40, .65, .9, 1, BLUE, 0, false),
                new Formation(false, EMPTY, 155, 48, .55, .9, 1, BLUE, 0, true),
                new Formation(false, EMPTY, 275, 34, -.5, .9, 1, BLUE, 0, true)
        };
    }

    static Satellites get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_satellites");
    }

    private static Satellites load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new Satellites();
        data.revision = tag.getInt("Revision");
        readSlots(tag, data.formations);
        for (Tag entry : tag.getList("Presets", Tag.TAG_COMPOUND)) {
            if (data.presets.size() >= MAX_PRESETS) break;
            var preset = (CompoundTag) entry;
            String name = preset.getString("Name");
            if (name.isBlank() || name.length() > 40) continue;
            try {
                data.presets.put(name, Formation.read(preset.getCompound("Formation")));
            } catch (IllegalArgumentException ignored) {
                // Invalid presets do not prevent the world opening.
            }
        }
        return data;
    }

    static void readSlots(CompoundTag tag, Formation[] formations) {
        for (int i = 0; i < SLOTS; i++) {
            if (!tag.contains("Slot" + i)) continue;
            try {
                formations[i] = Formation.read(tag.getCompound("Slot" + i));
            } catch (IllegalArgumentException ignored) {
                // Keep the default for an invalid slot.
            }
        }
    }

    private CompoundTag write(CompoundTag tag) {
        tag.putInt("Revision", revision);
        for (int i = 0; i < SLOTS; i++) tag.put("Slot" + i, formations[i].tag());
        return tag;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var list = new ListTag();
        presets.forEach((name, formation) -> {
            var preset = new CompoundTag();
            preset.putString("Name", name);
            preset.put("Formation", formation.tag());
            list.add(preset);
        });
        tag.put("Presets", list);
        return write(tag);
    }

    record View(CompoundTag tag) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "satellites_view"));
        static final StreamCodec<FriendlyByteBuf, View> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeNbt(packet.tag), buf -> new View(read(buf, 16384)));
        @Override public Type<View> type() { return TYPE; }
    }

    record Edit(int slot, int revision, CompoundTag tag) implements CustomPacketPayload {
        static final Type<Edit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "satellites_edit"));
        static final StreamCodec<FriendlyByteBuf, Edit> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeVarInt(packet.slot);
            buf.writeVarInt(packet.revision);
            buf.writeNbt(packet.tag);
        }, buf -> new Edit(buf.readVarInt(), buf.readVarInt(), read(buf, 4096)));
        @Override public Type<Edit> type() { return TYPE; }
    }

    private static CompoundTag read(FriendlyByteBuf buf, int limit) {
        var tag = buf.readNbt(NbtAccounter.create(limit));
        return tag instanceof CompoundTag compound ? compound : new CompoundTag();
    }

    static void network(RegisterPayloadHandlersEvent event) {
        var packets = event.registrar("2");
        packets.playToClient(View.TYPE, View.CODEC, (packet, context) -> SatellitesScreen.receive(packet.tag));
        packets.playToServer(Edit.TYPE, Edit.CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || !player.hasPermissions(2)) return;
            get(player.server).edit(player, packet);
        });
    }

    private void edit(ServerPlayer player, Edit packet) {
        if (packet.slot < 0 || packet.slot >= SLOTS) return;
        if (packet.revision != revision) {
            send(player, false, "conflict");
            return;
        }
        try {
            var requested = Formation.read(packet.tag);
            var prior = formations[packet.slot];
            long epoch = requested.azimuth == prior.azimuth && requested.speed == prior.speed
                    ? prior.epoch : player.server.overworld().getGameTime();
            formations[packet.slot] = new Formation(requested.enabled, requested.stars, requested.azimuth,
                    requested.elevation, requested.speed, requested.spacing, requested.size, requested.color, epoch, requested.dome);
        } catch (IllegalArgumentException invalid) {
            send(player, false, "invalid");
            return;
        }
        revision++;
        setDirty();
        for (var viewer : player.server.getPlayerList().getPlayers()) {
            send(viewer, false, viewer == player ? "saved" : "");
        }
    }

    private void send(ServerPlayer player, boolean open, String status) {
        var data = write(new CompoundTag());
        data.putBoolean("Open", open);
        data.putString("Status", status);
        PacketDistributor.sendToPlayer(player, new View(data));
    }

    static void sync(ServerPlayer player) { get(player.server).send(player, false, ""); }


    private static LiteralArgumentBuilder<CommandSourceStack> presetSlot(String operation, boolean save) {
        var name = Commands.argument("name", StringArgumentType.string());
        if (!save) name.suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                get(ctx.getSource().getServer()).presets.keySet(), builder));
        name.executes(c -> get(c.getSource().getServer()).preset(c.getSource(),
                IntegerArgumentType.getInteger(c, "slot") - 1, StringArgumentType.getString(c, "name"), save));
        return Commands.literal(operation).then(Commands.argument("slot", IntegerArgumentType.integer(1, SLOTS)).then(name));
    }

    private int preset(CommandSourceStack source, int slot, String name, boolean save) {
        if (save) {
            if (name.isBlank() || name.length() > 40 || name.chars().anyMatch(Character::isISOControl)) {
                source.sendFailure(UiText.component("satellites.preset_name"));
                return 0;
            }
            if (!presets.containsKey(name) && presets.size() >= MAX_PRESETS) {
                source.sendFailure(UiText.component("satellites.preset_limit", MAX_PRESETS));
                return 0;
            }
            presets.put(name, formations[slot]);
            setDirty();
        } else {
            var preset = presets.get(name);
            if (preset == null) return missing(source, name);
            formations[slot] = new Formation(preset.enabled, preset.stars, preset.azimuth, preset.elevation,
                    preset.speed, preset.spacing, preset.size, preset.color, source.getServer().overworld().getGameTime(), preset.dome);
            revision++;
            setDirty();
            for (var player : source.getServer().getPlayerList().getPlayers()) {
                send(player, false, "");
            }
        }
        source.sendSuccess(() -> UiText.component(save ? "satellites.preset_saved" : "satellites.preset_applied",
                name, slot + 1), false);
        return 1;
    }

    private int list(CommandSourceStack source) {
        if (presets.isEmpty()) source.sendSuccess(() -> UiText.component("satellites.preset_empty"), false);
        for (String name : presets.keySet()) source.sendSuccess(() -> Component.literal(name), false);
        return presets.size();
    }

    private int remove(CommandSourceStack source, String name) {
        if (presets.remove(name) == null) return missing(source, name);
        setDirty();
        source.sendSuccess(() -> UiText.component("satellites.preset_removed", name), false);
        return 1;
    }

    private static int missing(CommandSourceStack source, String name) {
        source.sendFailure(UiText.component("satellites.preset_missing", name));
        return 0;
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidsatellites").requires(source -> source.hasPermission(2))
                .executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    get(player.server).send(player, true, "");
                    return 1;
                }).then(Commands.literal("preset")
                        .then(presetSlot("save", true))
                        .then(presetSlot("apply", false))
                        .then(Commands.literal("list").executes(c -> get(c.getSource().getServer()).list(c.getSource())))
                        .then(Commands.literal("delete").then(Commands.argument("name", StringArgumentType.string())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        get(ctx.getSource().getServer()).presets.keySet(), builder))
                                .executes(c -> get(c.getSource().getServer()).remove(c.getSource(),
                                        StringArgumentType.getString(c, "name")))))));
    }
}
