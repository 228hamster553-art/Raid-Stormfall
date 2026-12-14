package dev.raidfrontier;

import io.netty.buffer.ByteBuf;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class GuideEditorMenu {
    private static ResourceLocation id(String key) { return ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID, key); }

    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(id("guide_editor_view"));
        static final StreamCodec<FriendlyByteBuf, View> CODEC = StreamCodec.of(
                (buf, view) -> buf.writeNbt(view.data), buf -> new View(read(buf, 131072)));
        @Override public Type<View> type() { return TYPE; }
    }

    record Edit(CompoundTag data) implements CustomPacketPayload {
        static final Type<Edit> TYPE = new Type<>(id("guide_editor_edit"));
        static final StreamCodec<FriendlyByteBuf, Edit> CODEC = StreamCodec.of(
                (buf, edit) -> buf.writeNbt(edit.data), buf -> new Edit(read(buf, 65536)));
        @Override public Type<Edit> type() { return TYPE; }
    }

    record Article(String id, Component body) implements CustomPacketPayload {
        static final Type<Article> TYPE = new Type<>(GuideEditorMenu.id("guide_article"));
        static final StreamCodec<RegistryFriendlyByteBuf, Article> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64), Article::id, ComponentSerialization.STREAM_CODEC, Article::body, Article::new);
        @Override public Type<Article> type() { return TYPE; }
    }

    private static CompoundTag read(FriendlyByteBuf buf, int limit) {
        var tag = buf.readNbt(NbtAccounter.create(limit));
        return tag instanceof CompoundTag compound ? compound : new CompoundTag();
    }

    static void network(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(View.TYPE, View.CODEC, (packet, context) -> GuideEditorScreen.receive(packet.data));
        registrar.playToClient(Article.TYPE, Article.CODEC, (packet, context) -> PdaScreen.receiveGuide(packet));
        registrar.playToServer(Edit.TYPE, Edit.CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || !player.hasPermissions(2) || !player.isAlive()) return;
            var catalog = GuideCatalog.get(player.server);
            String article = packet.data.getString("Id");
            int revision = packet.data.getInt("Revision");
            String action = packet.data.getString("Action");
            String status = switch (action) {
                case "select" -> "";
                case "save" -> catalog.write(revision, article, packet.data.getCompound("Content"));
                case "delete" -> catalog.remove(revision, article);
                case "starter" -> catalog.setStarter(revision, packet.data.getInt("Starter"));
                default -> "invalid";
            };
            if (action.equals("save") && status.equals("saved") && article.isEmpty()) article = catalog.lastId();
            send(player, catalog, article, false, status, action);
        });
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidguides").requires(source -> source.hasPermission(2)).executes(ctx -> {
            var player = ctx.getSource().getPlayerOrException();
            send(player, GuideCatalog.get(player.server), "", true, "", "");
            return 1;
        }));
    }

    private static void send(ServerPlayer player, GuideCatalog catalog, String article, boolean open, String status, String action) {
        var view = new CompoundTag();
        view.putBoolean("Open", open);
        view.putInt("Revision", catalog.revision());
        view.putInt("Starter", catalog.starter());
        view.putString("Status", status);
        view.putString("Action", action);
        view.put("Rows", catalog.labels(player, null));
        view.put("Document", catalog.document(article));
        PacketDistributor.sendToPlayer(player, new View(view));
    }

    static void readArticle(ServerPlayer player, String id) {
        var profiles = PdaProfile.get(player);
        var catalog = GuideCatalog.get(player.server);
        if (!profiles.has(player, FlashDrive.Driver.GUIDE) || !profiles.guides(player).contains(id)) return;
        PacketDistributor.sendToPlayer(player, new Article(id, catalog.body(player, id)));
    }
}
