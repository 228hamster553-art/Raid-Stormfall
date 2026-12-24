package dev.raidstormfall;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class AdminPanel {
    private static final Map<CommandDispatcher<CommandSourceStack>, Set<String>> ROOTS = new WeakHashMap<>();

    record Open(CompoundTag data) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "admin_panel"));
        static final StreamCodec<FriendlyByteBuf, Open> CODEC = StreamCodec.of(
                (buffer, packet) -> buffer.writeNbt(packet.data()),
                buffer -> new Open((CompoundTag) buffer.readNbt(NbtAccounter.create(1_048_576))));

        @Override public Type<Open> type() { return TYPE; }
    }

    static Set<String> rootNames(CommandDispatcher<CommandSourceStack> dispatcher) {
        var names = new HashSet<String>();
        dispatcher.getRoot().getChildren().forEach(node -> names.add(node.getName()));
        return names;
    }

    static void rememberCommands(CommandDispatcher<CommandSourceStack> dispatcher, Set<String> before) {
        var added = rootNames(dispatcher);
        added.removeAll(before);
        synchronized (ROOTS) { ROOTS.put(dispatcher, Set.copyOf(added)); }
    }

    static int open(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        if (!player.hasPermissions(2)) return 0;
        var dispatcher = source.getServer().getCommands().getDispatcher();
        Set<String> own;
        synchronized (ROOTS) { own = ROOTS.getOrDefault(dispatcher, Set.of()); }
        var entries = new ListTag();
        for (String root : own.stream().sorted().toList()) {
            var node = dispatcher.getRoot().getChild(root);
            if (node != null && node.canUse(source)) collect(source, node, new ArrayList<>(), new HashSet<>(), entries);
        }
        // Client commands are registered on NeoForge's separate client dispatcher.
        var mic = new ListTag();
        var literal = new CompoundTag();
        literal.putString("Name", "raidmic");
        mic.add(literal);
        var client = new CompoundTag();
        client.put("Path", mic);
        client.putBoolean("Client", true);
        entries.add(client);
        var data = new CompoundTag();
        data.put("Commands", entries);
        PacketDistributor.sendToPlayer(player, new Open(data));
        return 1;
    }

    private static void collect(CommandSourceStack source, CommandNode<CommandSourceStack> node,
                                List<CompoundTag> path, Set<CommandNode<CommandSourceStack>> stack, ListTag forms) {
        if (!node.canUse(source) || !stack.add(node)) return;
        path.add(describe(node));
        var redirect = node.getRedirect();
        if (node.getCommand() != null || redirect != null && redirect.getCommand() != null && redirect.canUse(source)) {
            var parts = new ListTag();
            parts.addAll(path);
            var form = new CompoundTag();
            form.put("Path", parts);
            forms.add(form);
        }
        var branches = redirect != null && redirect.canUse(source) ? redirect.getChildren() : node.getChildren();
        for (var child : branches.stream().sorted(Comparator.comparing(CommandNode::getName)).toList())
            collect(source, child, path, stack, forms);
        path.removeLast();
        stack.remove(node);
    }

    private static CompoundTag describe(CommandNode<CommandSourceStack> node) {
        var part = new CompoundTag();
        part.putString("Name", node.getName());
        if (node instanceof ArgumentCommandNode<CommandSourceStack, ?> argument) {
            var type = argument.getType();
            part.putBoolean("Arg", true);
            part.putString("Type", type.getClass().getSimpleName().replace("ArgumentType", "").replace("Argument", ""));
            switch (type) {
                case StringArgumentType strings -> part.putString("String", strings.getType().name());
                case IntegerArgumentType n -> bound(part, n.getMinimum(), n.getMaximum());
                case LongArgumentType n -> bound(part, n.getMinimum(), n.getMaximum());
                case FloatArgumentType n -> bound(part, n.getMinimum(), n.getMaximum());
                case DoubleArgumentType n -> bound(part, n.getMinimum(), n.getMaximum());
                default -> {}
            }
        }
        return part;
    }

    private static void bound(CompoundTag tag, Number min, Number max) {
        if (min.doubleValue() == -Double.MAX_VALUE || max.doubleValue() == Double.MAX_VALUE) return;
        tag.putString("Range", min + " … " + max);
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToClient(Open.TYPE, Open.CODEC, (packet, context) -> AdminPanelScreen.open(packet.data()));
    }

    private AdminPanel() {}
}
