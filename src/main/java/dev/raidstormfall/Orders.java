package dev.raidstormfall;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class Orders {
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, RaidStormfall.ID);
    static final DeferredHolder<MenuType<?>, MenuType<OrdersMenu>> MENU = MENUS.register("orders",
        () -> IMenuTypeExtension.create(OrdersMenu::read));

    record Action(int window, String action, String target, String title, String alias, String description, int hours)
            implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "order_action"));
        static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC = new StreamCodec<>() {
            public Action decode(RegistryFriendlyByteBuf buf) {
                return new Action(buf.readVarInt(), buf.readUtf(32), buf.readUtf(36), buf.readUtf(48),
                    buf.readUtf(32), buf.readUtf(300), buf.readVarInt());
            }
            public void encode(RegistryFriendlyByteBuf buf, Action action) {
                buf.writeVarInt(action.window); buf.writeUtf(action.action, 32); buf.writeUtf(action.target, 36);
                buf.writeUtf(action.title, 48); buf.writeUtf(action.alias, 32); buf.writeUtf(action.description, 300);
                buf.writeVarInt(action.hours);
            }
        };
        public Type<Action> type() { return TYPE; }
    }

    public static void register(IEventBus bus) {
        MENUS.register(bus);
        bus.addListener(Orders::network);
    }

    private static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(Action.TYPE, Action.CODEC, (action, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player) act(player, action);
        });
    }

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 == 0) OrdersData.get(server).expire(server, System.currentTimeMillis());
    }

    public static void open(ServerPlayer player) {
        BlockPos pos = player.blockPosition();
        BlockPos nearest = null;
        double best = 64;
        for (BlockPos candidate : BlockPos.betweenClosed(pos.offset(-8, -8, -8), pos.offset(8, 8, 8))) {
            double distance = candidate.distToCenterSqr(player.position());
            if (distance < best && station(player, candidate)) {
                nearest = candidate.immutable();
                best = distance;
            }
        }
        if (nearest != null) open(player, nearest);
        else say(player, "order.near_terminal");
    }

    private static boolean station(ServerPlayer player, BlockPos pos) {
        var state = player.level().getBlockState(pos);
        return state.is(RaidStormfall.TERMINAL.get()) || state.is(RaidStormfall.ELEVATOR.get());
    }

    public static void open(ServerPlayer player, BlockPos pos) {
        if (!player.isAlive() || player.isSpectator() || (pos != null && (!pos.closerToCenterThan(player.position(), 8) || !station(player, pos)))) return;
        OrdersData data = OrdersData.get(player.server);
        data.expire(player.server, System.currentTimeMillis());
        CompoundTag view = page("board");
        if (pos != null) view.putInt("Mail", data.mailboxSize(player.getUUID()));
        ListTag cards = new ListTag();
        for (CompoundTag order : data.orders.values()) {
            if (!visible(order, player, pos)) continue;
            CompoundTag card = new CompoundTag();
            card.putUUID("Id", order.getUUID("Id"));
            card.putString("Title", order.getString("Title"));
            card.putString("Alias", order.getString("Alias"));
            card.putString("State", order.getString("State"));
            card.putBoolean("Open", order.getString("State").equals("open"));
            card.putBoolean("Mine", OrdersData.owns(order, "Author", player.getUUID()));
            card.putBoolean("Taken", OrdersData.owns(order, "Worker", player.getUUID()));
            cards.add(0, card);
        }
        view.put("Cards", cards);
        show(player, pos, view);
    }

    private static CompoundTag page(String mode) {
        CompoundTag view = new CompoundTag();
        view.putString("Page", mode);
        return view;
    }

    private static void show(ServerPlayer player, BlockPos pos, CompoundTag view) {
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new OrdersMenu(id, inventory, pos, view),
            UiText.component("orders")), buf -> { buf.writeOptional(java.util.Optional.ofNullable(pos), (buffer, station) -> buffer.writeBlockPos(station)); buf.writeNbt(view); });
    }

    private static boolean visible(CompoundTag order, ServerPlayer player, BlockPos station) {
        if (OrdersData.owns(order, "Worker", player.getUUID())) return true;
        return station != null && ("open".equals(order.getString("State"))
                || OrdersData.owns(order, "Author", player.getUUID()));
    }

    private static void detail(ServerPlayer player, BlockPos pos, CompoundTag order, String mode) {
        show(player, pos, orderView(player, order, mode));
    }

    static ListTag pdaOrders(ServerPlayer player) {
        ListTag list = new ListTag();
        for (CompoundTag order : OrdersData.get(player.server).orders.values()) {
            if (visible(order, player, null)) list.add(orderView(player, order, "detail"));
        }
        return list;
    }

    private static CompoundTag orderView(ServerPlayer player, CompoundTag order, String mode) {
        CompoundTag view = page(mode);
        view.putUUID("Id", order.getUUID("Id"));
        for (String key : List.of("Title", "Alias", "Description", "State", "Comment", "Reason", "WorkerName"))
            view.putString(key, order.getString(key));
        view.putLong("Deadline", order.getLong("Deadline"));
        view.putInt("Hours", order.getInt("Hours"));
        view.putBoolean("Mine", OrdersData.owns(order, "Author", player.getUUID()));
        view.putBoolean("Taken", OrdersData.owns(order, "Worker", player.getUUID()));
        for (String key : List.of("Reward", "Required", "Goods")) {
            List<ItemStack> items = OrdersData.decode(OrdersData.stacks(order, key), player.registryAccess());
            view.put(key, OrderText.encode(items, player.registryAccess()));
        }
        return view;
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static void act(ServerPlayer player, Action action) {
        if (!(player.containerMenu instanceof OrdersMenu menu) || menu.containerId != action.window || !menu.stillValid(player)) return;
        if (menu.station == null && !action.action.equals("board")
                && !(menu.mode.equals("board") && action.action.equals("detail"))) return;
        OrdersData data = OrdersData.get(player.server);
        long now = System.currentTimeMillis();
        data.expire(player.server, now);
        if (action.action.equals("board")) { open(player, menu.station); return; }
        if (menu.mode.equals("board")) {
            switch (action.action) {
                case "new" -> show(player, menu.station, page("create"));
                case "claim" -> { data.claim(player); open(player, menu.station); }
                case "detail" -> {
                    UUID id;
                    try { id = UUID.fromString(action.target); } catch (IllegalArgumentException ex) { return; }
                    CompoundTag order = data.orders.get(id);
                    if (order != null && visible(order, player, menu.station)) detail(player, menu.station, order, "detail");
                    else open(player, menu.station);
                }
            }
            return;
        }
        if (menu.mode.equals("create")) {
            if (action.action.equals("publish")) create(player, menu, data, action, now);
            return;
        }
        CompoundTag order = data.orders.get(menu.view.getUUID("Id"));
        if (order == null || !visible(order, player, menu.station)) { open(player, menu.station); return; }
        String state = order.getString("State");
        boolean author = OrdersData.owns(order, "Author", player.getUUID());
        boolean worker = OrdersData.owns(order, "Worker", player.getUUID());
        if (menu.mode.equals("detail")) {
            switch (action.action) {
                case "take" -> {
                    if (!state.equals("open") || author) break;
                    if (count(data, "Worker", player) >= 3) { say(player, "order.limit_taken"); return; }
                    order.putUUID("Worker", player.getUUID());
                    order.putString("WorkerName", player.getGameProfile().getName());
                    order.putString("State", "taken");
                    order.putLong("Deadline", now + order.getInt("Hours") * OrdersData.HOUR);
                    data.setDirty();
                    notify(player.server, order.getUUID("Author"), "order.taken");
                    detail(player, menu.station, order, "detail");
                }
                case "submit" -> { if (worker && state.equals("taken")) detail(player, menu.station, order, "submit"); }
                case "review" -> { if (author && state.equals("review")) detail(player, menu.station, order, "review"); }
                case "cancel" -> { if (author) detail(player, menu.station, order, "cancel"); }
            }
        } else if (menu.mode.equals("submit") && worker && state.equals("taken") && action.action.equals("deliver")) {
            List<ItemStack> offered = menu.contents(0);
            String comment = action.description.strip();
            if (comment.length() < 5) { say(player, "order.short_comment"); return; }
            List<ItemStack> required=OrdersData.decode(OrdersData.stacks(order,"Required"),player.registryAccess());
            long credits=BunkerEconomy.total(required,false), cds=BunkerEconomy.total(required,true);
            if(credits>0&&BunkerEconomy.total(offered,false)!=credits
                    ||cds>0&&BunkerEconomy.total(offered,true)!=cds) {
                player.sendSystemMessage(UiText.component("economy.order_amounts",credits,cds));
                return;
            }
            if (!meets(required, offered)) {
                say(player, "order.missing_items"); return;
            }
            order.put("Goods", OrdersData.encode(offered, player.registryAccess()));
            order.putString("Comment", comment);
            order.putString("State", "review");
            order.putLong("Deadline", now + 24 * OrdersData.HOUR);
            data.setDirty();
            menu.commitDeposit();
            notify(player.server, order.getUUID("Author"), "order.awaiting_review");
            detail(player, menu.station, order, "detail");
        } else if (author && action.action.equals("decide") && (menu.mode.equals("cancel") || menu.mode.equals("review"))) {
            boolean review = menu.mode.equals("review");
            int choice = action.hours;
            if (review && !state.equals("review") || choice > 5 || choice < (review ? -1 : 2)) return;
            if (choice == -1) {
                data.settle(order, true, true);
            } else if (choice <= 1) {
                String reason = action.description.strip();
                if (reason.length() < 5) { say(player, "order.short_reason"); return; }
                data.deliver(order.getUUID(choice == 1 ? "Author" : "Worker"), OrdersData.stacks(order, "Goods"));
                order.remove("Goods"); order.remove("Comment");
                order.putString("State", "taken");
                order.putString("Reason", truncate(reason, 240));
                order.putLong("Deadline", now + order.getInt("Hours") * OrdersData.HOUR);
                data.setDirty();
            } else {
                data.settle(order, choice % 2 == 1, choice >= 4);
            }
            if (order.hasUUID("Worker")) notify(player.server, order.getUUID("Worker"), "order.decided");
            open(player, menu.station);
        }
    }

    private static long count(OrdersData data, String role, ServerPlayer player) {
        return data.orders.values().stream().filter(order -> OrdersData.owns(order, role, player.getUUID())).count();
    }

    private static void create(ServerPlayer player, OrdersMenu menu, OrdersData data, Action action, long now) {
        String title = action.title.strip(), alias = action.alias.strip(), description = action.description.strip();
        if (title.length() < 3 || alias.isEmpty() || description.length() < 8 || action.hours < 1 || action.hours > 720) {
            say(player, "order.invalid"); return;
        }
        if (data.orders.size() >= 50 || count(data, "Author", player) >= 3) {
            say(player, "order.limit"); return;
        }
        List<ItemStack> reward = menu.contents(0);
        if (reward.isEmpty()) { say(player, "order.no_reward"); return; }
        UUID id = UUID.randomUUID();
        CompoundTag order = new CompoundTag();
        order.putUUID("Id", id); order.putUUID("Author", player.getUUID());
        order.putString("State", "open"); order.putString("Title", title);
        order.putString("Alias", alias); order.putString("Description", description);
        order.putInt("Hours", action.hours); order.putLong("Deadline", now + 12 * OrdersData.HOUR);
        order.put("Reward", OrdersData.encode(reward, player.registryAccess()));
        order.put("Required", OrdersData.encode(menu.contents(9), player.registryAccess()));
        data.orders.put(id, order);
        data.setDirty();
        menu.commitDeposit();
        open(player, menu.station);
    }

    static boolean meets(List<ItemStack> required, List<ItemStack> offered) {
        if(BunkerEconomy.total(offered,false)<BunkerEconomy.total(required,false)
                ||BunkerEconomy.total(offered,true)<BunkerEconomy.total(required,true))return false;
        List<ItemStack> available = offered.stream().map(ItemStack::copy).toList();
        for (ItemStack sample : required) {
            if(BunkerEconomy.isMoney(sample))continue;
            int left = sample.getCount();
            for (ItemStack stack : available) {
                if (!ItemStack.isSameItemSameComponents(sample, stack)) continue;
                int used = Math.min(left, stack.getCount());
                stack.shrink(used);
                left -= used;
                if (left == 0) break;
            }
            if (left != 0) return false;
        }
        return true;
    }

    static void notify(MinecraftServer server, UUID recipient, String message) {
        ServerPlayer player = server.getPlayerList().getPlayer(recipient);
        if (player != null) Notices.send(player, UiText.component(message));
    }

    private static void say(ServerPlayer player, String message) {
        player.sendSystemMessage(UiText.component(message));
    }
}
